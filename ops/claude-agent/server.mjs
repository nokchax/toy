// 상주 Claude Code 세션 중계 서버.
// bot 이 일반 글을 POST /chat 으로 보내면 채팅마다 띄워 둔 `claude -p --input-format stream-json` 세션에 넘기고 답을 돌려준다.
// - 도구는 toy MCP(internal)만. Claude Code 기본 도구(Bash · 파일 등)는 끄고 ToolSearch 만 둔다.
//   toy 도구 설명은 처음에 넘기지 않고(ENABLE_TOOL_SEARCH) 쓸 때 ToolSearch 로 불러온다. 기본 입력 약 11.7k → 3.7k 토큰.
//   이 채팅에서 쓸 일이 없는 운영 도구(HIDDEN_TOOLS)는 아예 빼 둔다.
// - AUTO_TOOLS 밖의 도구(지우기 · 크롤 바꾸기 등)는 권한 게이트(gate.mjs)를 거친다: /chat 응답이 status=confirm 으로 끝나고,
//   bot 이 ▶ 실행 / ✋ 그만 버튼을 보여 준 뒤 POST /confirm 으로 결과를 넘기면 이어서 처리한다.
// - 세션은 대화를 기억한다 ("방금 것"). 20턴 · 12시간 · 컨텍스트 60k 토큰을 넘거나, 턴이 실패하거나, 프로세스가 죽으면
//   다음 글에서 새로 띄운다 (도구 결과가 쌓이면 느려지고 오래된 결제를 "방금 것" 으로 헷갈린다).
//   도구 목록은 세션을 띄울 때 받는다. internal 을 배포하면 워크플로가 이 컨테이너를 재시작해 새 목록을 받게 한다.
// - 토큰(CLAUDE_CODE_OAUTH_TOKEN)이 없으면 /chat 이 503 disabled 를 돌려주고 bot 은 API 라우터로 처리한다.
import http from 'node:http'
import fs from 'node:fs'
import { spawn } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import readline from 'node:readline'

const PORT = Number(process.env.AGENT_PORT ?? 8091)
const TOKEN = process.env.CLAUDE_CODE_OAUTH_TOKEN ?? ''
// 로컬 시험용: 토큰 없이 이 컴퓨터의 Claude Code 로그인을 쓴다
const LOCAL_AUTH = process.env.AGENT_LOCAL_AUTH === '1'
const INTERNAL_URL = process.env.TOY_INTERNAL_URL ?? 'http://internal:8090'
const INTERNAL_KEY = process.env.TOY_INTERNAL_API_KEY ?? ''
const MODEL = process.env.CLAUDE_AGENT_MODEL || 'haiku'
const APP_DIR = process.env.AGENT_APP_DIR ?? '/app'
const LOG_FILE = process.env.AGENT_LOG_FILE ?? `${APP_DIR}/logs/toy-claude-agent.log`
const SYSTEM_PROMPT = fs.readFileSync(`${APP_DIR}/system-prompt.md`, 'utf8')

const TURN_TIMEOUT_MS = 120_000
const CONFIRM_TIMEOUT_MS = 10 * 60_000
const MAX_TURNS = 20
const MAX_AGE_MS = 12 * 60 * 60_000
/** 마지막 모델 호출의 입력(새 입력 + 캐시 쓰기 + 캐시 읽기)이 이만큼 넘으면 다음 글에서 세션을 바꾼다 */
const MAX_CONTEXT_TOKENS = 60_000
const LOG_MAX_BYTES = 20 * 1024 * 1024

/** 묻지 않고 쓰는 도구: 조회 + 되돌릴 수 있는 가계부 기록 · 고치기 + 태그 + 캘린더. 나머지(지우기 등)는 사람 확인 */
const AUTO_TOOLS = [
  'ledger_raw_messages', 'ledger_withdrawals', 'ledger_transactions', 'ledger_questions', 'ledger_summary', 'ledger_month_report', 'ledger_categories',
  'ledger_answer_question', 'ledger_add_manual', 'ledger_update_items', 'ledger_recategorize', 'ledger_edit_payment', 'ledger_reask',
  'ledger_restore_transaction', 'ledger_restore_deleted', 'ledger_skip_question', 'ledger_add_category',
  'ledger_tags', 'ledger_tag_report', 'ledger_create_tag', 'ledger_tag_transaction', 'ledger_untag_transaction', 'ledger_delete_tag',
  'list_crawls', 'get_crawl', 'crawl_history', 'crawl_values', 'preview_crawl',
  'calendar_list', 'calendar_add', 'calendar_update', 'calendar_delete',
  'habit_list', 'habit_today', 'habit_history', 'habit_add', 'habit_update', 'habit_check',
  'app_logs',
].map((t) => `mcp__toy__${t}`)

/** 모델에게 보이지 않게 빼는 도구: 주문내역 브라우저 준비 · 원문 다시 처리는 사람이 Claude Code 에서 직접 쓰는 운영 도구다 */
const HIDDEN_TOOLS = [
  'order_browser_login', 'order_browser_close', 'order_browser_open', 'order_browser_get',
  'reprocess_ledger',
].map((t) => `mcp__toy__${t}`)

/** 모델 호출 한 번의 입력 토큰 전체 */
const inputOf = (u) => (u?.input_tokens ?? 0) + (u?.cache_creation_input_tokens ?? 0) + (u?.cache_read_input_tokens ?? 0)

// ── 로그: ECS JSON 한 줄씩 (logs 볼륨 → Fluent Bit → OpenSearch). 글 원문은 bot 로그에 있으니 여기는 길이 · 도구 · 시간만 ──
function log(level, message, fields = {}) {
  const line = JSON.stringify({ '@timestamp': new Date().toISOString(), log: { level, logger: 'claude-agent' }, service: { name: 'toy-claude-agent' }, message, ...fields })
  console.log(line)
  try {
    if (fs.existsSync(LOG_FILE) && fs.statSync(LOG_FILE).size > LOG_MAX_BYTES) fs.renameSync(LOG_FILE, `${LOG_FILE}.1`)
    fs.appendFileSync(LOG_FILE, line + '\n')
  } catch { /* 파일 로그 실패는 무시 (콘솔에는 남음) */ }
}

const shortId = () => randomBytes(4).toString('hex')

// ── 세션: 채팅 하나에 claude 프로세스 하나 ──
class Session {
  constructor(chatId) {
    this.chatId = chatId
    this.startedAt = Date.now()
    this.turns = 0
    this.contextTokens = 0 // 마지막 모델 호출의 입력 토큰
    this.waiter = null // 지금 턴의 결과를 기다리는 쪽 { resolve, reject, timer, tools }
    this.pending = null // 사람 확인을 기다리는 도구 { id, tool, input, resolve, timer }
    this.lock = Promise.resolve()
    this.dead = false

    const mcpConfig = `/tmp/mcp-${chatId}-${shortId()}.json`
    fs.writeFileSync(mcpConfig, JSON.stringify({
      mcpServers: {
        toy: { type: 'http', url: `${INTERNAL_URL}/mcp`, headers: { Authorization: `Bearer ${INTERNAL_KEY}` } },
        gate: { type: 'stdio', command: 'node', args: [`${APP_DIR}/gate.mjs`], env: { AGENT_RELAY_URL: `http://127.0.0.1:${PORT}`, AGENT_CHAT_ID: String(chatId) } },
      },
    }), { mode: 0o600 })
    this.mcpConfig = mcpConfig

    const args = [
      '-p', '--input-format', 'stream-json', '--output-format', 'stream-json', '--verbose',
      '--model', MODEL, '--tools', 'ToolSearch', '--strict-mcp-config', '--mcp-config', mcpConfig,
      '--allowedTools', ['ToolSearch', ...AUTO_TOOLS].join(','), '--disallowedTools', HIDDEN_TOOLS.join(','),
      '--permission-prompt-tool', 'mcp__gate__approve',
      '--system-prompt', SYSTEM_PROMPT, '--no-session-persistence', '--setting-sources', '',
    ]
    const env = { ...process.env, ENABLE_TOOL_SEARCH: 'true' }
    if (!LOCAL_AUTH) env.CLAUDE_CODE_OAUTH_TOKEN = TOKEN
    this.proc = spawn('claude', args, { env, stdio: ['pipe', 'pipe', 'pipe'] })
    this.proc.stderr.on('data', (d) => log('WARN', 'claude stderr', { chatId: String(chatId), stderr: String(d).slice(0, 500) }))
    this.proc.on('exit', (code) => this.close(`claude 가 끝남 (exit ${code})`))
    readline.createInterface({ input: this.proc.stdout }).on('line', (line) => this.onEvent(line))
    log('INFO', '세션 시작', { chatId: String(chatId), model: MODEL })
  }

  get expired() {
    return this.dead || this.turns >= MAX_TURNS || Date.now() - this.startedAt > MAX_AGE_MS || this.contextTokens > MAX_CONTEXT_TOKENS
  }

  onEvent(line) {
    let ev
    try { ev = JSON.parse(line) } catch { return }
    if (ev.type === 'assistant') {
      // 모델 호출마다 오는 usage: 마지막 호출의 입력이 지금 컨텍스트 크기다
      if (ev.message?.usage) this.contextTokens = inputOf(ev.message.usage)
      if (this.waiter) for (const b of ev.message?.content ?? []) if (b.type === 'tool_use') this.waiter.tools.push(b.name.replace('mcp__toy__', ''))
    }
    if (ev.type === 'result' && this.waiter) {
      const { resolve, timer, tools, started } = this.waiter
      clearTimeout(timer)
      this.waiter = null
      const usage = ev.usage ?? {}
      // usage 는 이 턴의 모델 호출을 모두 더한 값. contextTokens 는 마지막 호출의 입력 (세션 교체 기준)
      log('INFO', '턴 끝', {
        chatId: String(this.chatId), turnResult: ev.subtype, tools, elapsedTime: Date.now() - started, turn: this.turns,
        inputTokens: usage.input_tokens, cacheCreationTokens: usage.cache_creation_input_tokens, cacheReadTokens: usage.cache_read_input_tokens,
        outputTokens: usage.output_tokens, contextTokens: this.contextTokens,
      })
      if (ev.is_error) {
        // 실패한 세션은 다시 쓰지 않는다: 다음 글은 새 세션(도구 목록 · 연결을 새로 받음)으로. 이번 글은 bot 이 API 라우터로 처리한다
        resolve({ status: 'error', message: ev.result || ev.subtype })
        this.close(`턴 실패 (${ev.subtype})`)
      } else {
        resolve({ status: 'ok', text: ev.result ?? '' })
      }
    }
  }

  /** 다음 결과(답 · 확인 요청)를 기다린다 */
  wait() {
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.waiter = null
        this.close('턴이 너무 오래 걸림')
        resolve({ status: 'error', message: `응답이 ${TURN_TIMEOUT_MS / 1000}초 안에 오지 않았다` })
      }, TURN_TIMEOUT_MS)
      this.waiter = { resolve, timer, tools: [], started: Date.now() }
    })
  }

  /** 사람이 보낸 글 하나 → 답 또는 확인 요청 */
  send(text) {
    this.turns++
    const result = this.wait()
    this.proc.stdin.write(JSON.stringify({ type: 'user', message: { role: 'user', content: text } }) + '\n')
    return result
  }

  /** 게이트가 물어 옴: 지금 턴을 확인 요청으로 끝내고, 사람이 고를 때까지 게이트를 기다리게 한다 */
  askPermission(tool, input) {
    return new Promise((resolveDecision) => {
      const id = shortId()
      const timer = setTimeout(() => this.decide(id, false, '10분 안에 확인하지 않아 취소'), CONFIRM_TIMEOUT_MS)
      this.pending = { id, tool, input, resolve: resolveDecision, timer }
      log('INFO', '사람 확인 요청', { chatId: String(this.chatId), tool, confirmId: id })
      if (this.waiter) {
        const { resolve, timer: turnTimer } = this.waiter
        clearTimeout(turnTimer)
        this.waiter = null
        resolve({ status: 'confirm', confirmId: id, tool: tool.replace('mcp__toy__', ''), input })
      }
    })
  }

  /** 사람의 결정을 게이트에 넘기고, 이어지는 결과를 기다린다 */
  decide(id, approve, reason) {
    const p = this.pending
    if (!p || p.id !== id) return null
    clearTimeout(p.timer)
    this.pending = null
    log('INFO', approve ? '사람이 실행을 허락' : '사람이 실행을 거절', { chatId: String(this.chatId), tool: p.tool, confirmId: id })
    const next = this.dead ? Promise.resolve({ status: 'error', message: '세션이 끝났다' }) : this.wait()
    p.resolve(approve ? { behavior: 'allow', updatedInput: p.input } : { behavior: 'deny', message: reason ?? '사람이 실행하지 않기로 했다' })
    return next
  }

  close(reason) {
    if (this.dead) return
    this.dead = true
    log('INFO', '세션 끝', { chatId: String(this.chatId), reason, turns: this.turns, contextTokens: this.contextTokens })
    if (this.pending) { clearTimeout(this.pending.timer); this.pending.resolve({ behavior: 'deny', message: '세션이 끝났다' }); this.pending = null }
    if (this.waiter) { clearTimeout(this.waiter.timer); this.waiter.resolve({ status: 'error', message: reason }); this.waiter = null }
    try { this.proc.kill() } catch { /* 이미 끝남 */ }
    try { fs.unlinkSync(this.mcpConfig) } catch { /* 없음 */ }
  }
}

const sessions = new Map()

function session(chatId) {
  let s = sessions.get(chatId)
  if (s && s.expired && !s.pending) { s.close('세션 교체'); s = null }
  if (!s) { s = new Session(chatId); sessions.set(chatId, s) }
  return s
}

/** 채팅마다 한 번에 하나씩 */
function serial(s, task) {
  const run = s.lock.then(task, task)
  s.lock = run.catch(() => {})
  return run
}

// ── HTTP ──
async function body(req) {
  const chunks = []
  for await (const c of req) chunks.push(c)
  return chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {}
}

function reply(res, code, obj) {
  res.writeHead(code, { 'content-type': 'application/json; charset=utf-8' })
  res.end(JSON.stringify(obj))
}

const enabled = () => LOCAL_AUTH || TOKEN.length > 0

http.createServer(async (req, res) => {
  try {
    if (req.method === 'GET' && req.url === '/health') return reply(res, 200, { enabled: enabled(), sessions: sessions.size, model: MODEL })

    if (req.method === 'POST' && req.url === '/internal/permission') {
      // 같은 컨테이너의 게이트만 부른다
      if (!['127.0.0.1', '::1', '::ffff:127.0.0.1'].includes(req.socket.remoteAddress)) return reply(res, 403, { behavior: 'deny', message: 'forbidden' })
      const { chatId, tool, input } = await body(req)
      const s = sessions.get(String(chatId))
      if (!s) return reply(res, 200, { behavior: 'deny', message: '세션이 없다' })
      return reply(res, 200, await s.askPermission(tool, input))
    }

    if (req.method === 'POST' && req.url === '/chat') {
      if (!enabled()) return reply(res, 503, { status: 'disabled', message: 'CLAUDE_CODE_OAUTH_TOKEN 이 없다' })
      const { chatId, text } = await body(req)
      const s = session(String(chatId))
      // 확인을 기다리는 중에 새 글이 오면 그 작업은 하지 않는다
      if (s.pending) await s.decide(s.pending.id, false, '사람이 확인 대신 새 글을 보냈다')
      log('INFO', '글 받음', { chatId: String(chatId), length: String(text ?? '').length })
      return reply(res, 200, await serial(s, () => s.send(String(text ?? ''))))
    }

    if (req.method === 'POST' && req.url === '/confirm') {
      const { chatId, confirmId, approve } = await body(req)
      const s = sessions.get(String(chatId))
      const next = s?.decide(String(confirmId), approve === true)
      if (!next) return reply(res, 200, { status: 'error', message: '이미 끝났거나 없는 확인이다' })
      return reply(res, 200, await serial(s, () => next))
    }

    reply(res, 404, { status: 'error', message: 'not found' })
  } catch (e) {
    log('ERROR', '요청 처리 실패', { error: { message: String(e?.message ?? e), stack_trace: String(e?.stack ?? '').slice(0, 2000) } })
    reply(res, 500, { status: 'error', message: String(e?.message ?? e) })
  }
}).listen(PORT, () => log('INFO', `claude-agent 시작 (port ${PORT}, ${enabled() ? '켜짐' : '꺼짐: 토큰 없음'}, model ${MODEL})`))
