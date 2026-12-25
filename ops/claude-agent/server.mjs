import http from 'node:http'
import fs from 'node:fs'
import { spawn } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import readline from 'node:readline'

const PORT = Number(process.env.AGENT_PORT ?? 8091)
const TOKEN = process.env.CLAUDE_CODE_OAUTH_TOKEN ?? ''
const LOCAL_AUTH = process.env.AGENT_LOCAL_AUTH === '1'
const INTERNAL_URL = process.env.TOY_INTERNAL_URL ?? 'http://api:8090'
const INTERNAL_KEY = process.env.TOY_INTERNAL_API_KEY ?? ''
const MODEL = process.env.CLAUDE_AGENT_MODEL || 'haiku'
const APP_DIR = process.env.AGENT_APP_DIR ?? '/app'
const LOG_FILE = process.env.AGENT_LOG_FILE ?? `${APP_DIR}/logs/toy-claude-agent.log`
const SYSTEM_PROMPT = fs.readFileSync(`${APP_DIR}/system-prompt.md`, 'utf8')

const TURN_TIMEOUT_MS = 120_000
const CONFIRM_TIMEOUT_MS = 10 * 60_000
const MAX_TURNS = 20
const MAX_AGE_MS = 12 * 60 * 60_000
const MAX_CONTEXT_TOKENS = 60_000
const LOG_MAX_BYTES = 20 * 1024 * 1024

const AUTO_TOOLS = [
  'ledger_raw_messages', 'ledger_withdrawals', 'ledger_transactions', 'ledger_questions', 'ledger_summary', 'ledger_month_report', 'ledger_categories',
  'ledger_answer_question', 'ledger_add_manual', 'ledger_update_items', 'ledger_recategorize', 'ledger_edit_payment', 'ledger_reask',
  'ledger_restore_transaction', 'ledger_restore_deleted', 'ledger_skip_question', 'ledger_add_category',
  'ledger_tags', 'ledger_tag_report', 'ledger_create_tag', 'ledger_tag_transaction', 'ledger_untag_transaction', 'ledger_delete_tag',
  'list_crawls', 'get_crawl', 'crawl_history', 'crawl_values', 'preview_crawl',
  'calendar_list', 'calendar_add', 'calendar_update', 'calendar_delete',
  'habit_list', 'habit_today', 'habit_history', 'habit_add', 'habit_update', 'habit_check',
  'todo_list', 'todo_add', 'todo_edit', 'todo_done', 'todo_undo',
  'app_logs',
].map((t) => `mcp__toy__${t}`)

const HIDDEN_TOOLS = [
  'order_browser_login', 'order_browser_close', 'order_browser_open', 'order_browser_get',
  'reprocess_ledger',
].map((t) => `mcp__toy__${t}`)

const inputOf = (u) => (u?.input_tokens ?? 0) + (u?.cache_creation_input_tokens ?? 0) + (u?.cache_read_input_tokens ?? 0)

function log(level, message, fields = {}) {
  const line = JSON.stringify({ '@timestamp': new Date().toISOString(), log: { level, logger: 'claude-agent' }, service: { name: 'toy-claude-agent' }, message, ...fields })
  console.log(line)
  try {
    if (fs.existsSync(LOG_FILE) && fs.statSync(LOG_FILE).size > LOG_MAX_BYTES) fs.renameSync(LOG_FILE, `${LOG_FILE}.1`)
    fs.appendFileSync(LOG_FILE, line + '\n')
  } catch {}
}

const shortId = () => randomBytes(4).toString('hex')

class Session {
  constructor(chatId) {
    this.chatId = chatId
    this.startedAt = Date.now()
    this.turns = 0
    this.contextTokens = 0
    this.waiter = null
    this.pending = null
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
      // usage 는 이 턴의 모델 호출을 모두 더한 값
      log('INFO', '턴 끝', {
        chatId: String(this.chatId), turnResult: ev.subtype, tools, elapsedTime: Date.now() - started, turn: this.turns,
        inputTokens: usage.input_tokens, cacheCreationTokens: usage.cache_creation_input_tokens, cacheReadTokens: usage.cache_read_input_tokens,
        outputTokens: usage.output_tokens, contextTokens: this.contextTokens,
      })
      if (ev.is_error) {
        resolve({ status: 'error', message: ev.result || ev.subtype })
        this.close(`턴 실패 (${ev.subtype})`)
      } else {
        resolve({ status: 'ok', text: ev.result ?? '' })
      }
    }
  }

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

  send(text) {
    this.turns++
    const result = this.wait()
    this.proc.stdin.write(JSON.stringify({ type: 'user', message: { role: 'user', content: text } }) + '\n')
    return result
  }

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
    try { this.proc.kill() } catch {}
    try { fs.unlinkSync(this.mcpConfig) } catch {}
  }
}

const sessions = new Map()

function session(chatId) {
  let s = sessions.get(chatId)
  if (s && s.expired && !s.pending) { s.close('세션 교체'); s = null }
  if (!s) { s = new Session(chatId); sessions.set(chatId, s) }
  return s
}

function serial(s, task) {
  const run = s.lock.then(task, task)
  s.lock = run.catch(() => {})
  return run
}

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
