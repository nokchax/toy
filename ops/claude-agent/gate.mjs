// 권한 게이트 (stdio MCP 서버, claude 세션마다 하나). 자동으로 허용하지 않은 도구를 쓰려 할 때 claude 가 부른다.
// 중계 서버(server.mjs)에 물어보고, 사람이 봇의 ▶ 실행 / ✋ 그만 버튼을 누를 때까지 기다린다.
import readline from 'node:readline'

const RELAY = process.env.AGENT_RELAY_URL
const CHAT_ID = process.env.AGENT_CHAT_ID
const send = (obj) => process.stdout.write(JSON.stringify(obj) + '\n')

const rl = readline.createInterface({ input: process.stdin })
rl.on('line', async (line) => {
  let msg
  try { msg = JSON.parse(line) } catch { return }
  const { id, method, params } = msg
  if (method === 'initialize') {
    send({ jsonrpc: '2.0', id, result: { protocolVersion: params?.protocolVersion ?? '2025-06-18', capabilities: { tools: {} }, serverInfo: { name: 'gate', version: '1' } } })
  } else if (method === 'tools/list') {
    send({ jsonrpc: '2.0', id, result: { tools: [{ name: 'approve', description: '사람 확인', inputSchema: { type: 'object', properties: { tool_name: { type: 'string' }, input: { type: 'object' } }, required: ['tool_name', 'input'] } }] } })
  } else if (method === 'tools/call') {
    let decision
    try {
      const res = await fetch(`${RELAY}/internal/permission`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ chatId: CHAT_ID, tool: params?.arguments?.tool_name, input: params?.arguments?.input ?? {} }),
      })
      decision = await res.json()
    } catch (e) {
      decision = { behavior: 'deny', message: `확인을 받지 못했다 (${e.message})` }
    }
    send({ jsonrpc: '2.0', id, result: { content: [{ type: 'text', text: JSON.stringify(decision) }] } })
  } else if (id !== undefined) {
    send({ jsonrpc: '2.0', id, result: {} })
  }
})
