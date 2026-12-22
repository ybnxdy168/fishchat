import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer as createNetServer } from 'node:net'
import { createServer as createHttpServer } from 'node:http'
import { get as httpsGet } from 'node:https'
import { Readable } from 'node:stream'
import { once } from 'node:events'
import { createHash } from 'node:crypto'
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { apply } from '../index.js'
import { WebSocket } from '../vendor/ws/wrapper.mjs'

function freePort() {
  return new Promise((resolvePort, reject) => {
    const server = createNetServer()
    server.on('error', reject)
    server.listen(0, '127.0.0.1', () => {
      const port = server.address().port
      server.close(() => resolvePort(port))
    })
  })
}

async function waitForHealth(port, timeout = 4000) {
  const ended = Date.now() + timeout
  let last = null
  while (Date.now() < ended) {
    try {
      const res = await fetch(`http://127.0.0.1:${port}/health`)
      if (res.ok) return await res.json()
    } catch (error) {
      last = error
    }
    await new Promise((r) => setTimeout(r, 50))
  }
  throw new Error(`server on ${port} did not become ready: ${last?.message || 'timeout'}`)
}

class FakeHost {
  constructor(options = {}) {
    this.options = options
    this.name = options.name || '小肥鱼'
    this.token = options.token
    this.port = options.port
    this.dataDir = options.dataDir || mkdtempSync(join(tmpdir(), 'fishchat-test-'))
    this.listeners = new Map()
    this.routes = new Map()
    this.services = {}
    this.agents = new Map()
    this.followups = []
    this.cleanups = []
    this.sessionSeq = new Map()
    this.replyDelays = options.replyDelays || [20, 15]
    this.replyChain = Promise.resolve()
    this.autoReply = options.autoReply !== false
    this.pendingReplies = 0

    const self = this
    const agents = {
      get: (id) => self.agents.get(String(id)),
      list: () => [...self.agents.values()],
      roots: () => [...self.agents.values()],
      resume: async () => { throw new Error('not implemented in fake host') },
    }
    this.services.agents = agents
    this.services.attachments = { admitPromptContent: async (content) => content }
    this.services.connection = { requestRejection: () => 0 }
    this.services.sessionTitle = { get: () => ({ title: '测试会话' }) }
    this.services.webServer = {
      register: (route) => {
        self.routes.set(route.path, route)
        return () => self.routes.delete(route.path)
      },
    }
    this.ctx = {
      get: (name) => self.services[name],
      on: (event, handler) => {
        const list = self.listeners.get(event) || []
        list.push(handler)
        self.listeners.set(event, list)
        return () => {
          const current = self.listeners.get(event) || []
          const index = current.indexOf(handler)
          if (index >= 0) current.splice(index, 1)
        }
      },
      effect: (fn) => {
        const cleanup = fn()
        if (typeof cleanup === 'function') self.cleanups.push(cleanup)
      },
      webServer: this.services.webServer,
    }
  }

  addAgent(id, title = '') {
    const self = this
    const session = {
      id,
      header: { id, origin: undefined, cwd: '' },
      title,
    }
    const agent = {
      id,
      session,
      status: 'idle',
      async followup(message) {
        self.followups.push({ sessionId: id, message })
        self.emit('session/event', session, {
          type: 'user/message',
          seq: self.nextSeq(id),
          time: Date.now(),
          data: { ...message },
        })
        agent.status = 'running'
        self.emit('agent/status', { agent, status: 'running' })
        if (self.autoReply) self.enqueueReply(session, agent, message)
        return undefined
      },
    }
    this.agents.set(id, agent)
    return agent
  }

  nextSeq(id) {
    const next = (this.sessionSeq.get(id) || 0) + 1
    this.sessionSeq.set(id, next)
    return next
  }

  emit(event, ...args) {
    for (const handler of [...(this.listeners.get(event) || [])]) handler(...args)
  }

  enqueueReply(session, agent, message) {
    const text = (message.content || []).filter((b) => b && b.type === 'text').map((b) => b.text).join('\n')
    this.pendingReplies += 1
    this.replyChain = this.replyChain.then(async () => {
      try {
        await new Promise((r) => setTimeout(r, this.replyDelays[0]))
        this.emit('session/event', session, {
          type: 'assistant/message',
          seq: this.nextSeq(session.id),
          time: Date.now(),
          data: {
            turn: 1,
            step: 1,
            message: {
              id: `a-${session.id}-${Math.random().toString(36).slice(2)}`,
              role: 'assistant',
              source: { kind: 'model', provider: 'test', model: 'test' },
              content: [{ type: 'text', text: `收到：${text}` }],
            },
            stream: [],
          },
        })
        await new Promise((r) => setTimeout(r, this.replyDelays[1]))
        this.emit('session/event', session, {
          type: 'assistant/message',
          seq: this.nextSeq(session.id),
          time: Date.now(),
          data: {
            turn: 1,
            step: 2,
            message: {
              id: `b-${session.id}-${Math.random().toString(36).slice(2)}`,
              role: 'assistant',
              source: { kind: 'model', provider: 'test', model: 'test' },
              content: [{ type: 'text', text: '嗯嗯' }],
            },
            stream: [],
          },
        })
        await new Promise((r) => setTimeout(r, 10))
        this.emit('session/event', session, {
          type: 'turn/end',
          seq: this.nextSeq(session.id),
          time: Date.now(),
          data: { turn: 1, reason: { kind: 'completed' } },
        })
      } finally {
        this.pendingReplies -= 1
        if (this.pendingReplies === 0) {
          agent.status = 'idle'
          this.emit('agent/status', { agent, status: 'idle' })
        }
      }
    })
  }

  /** Manually emit an assistant message (used while a phone is offline). */
  say(sessionId, text) {
    const agent = this.agents.get(sessionId)
    if (!agent) throw new Error(`unknown fake session ${sessionId}`)
    this.emit('session/event', agent.session, {
      type: 'assistant/message',
      seq: this.nextSeq(sessionId),
      time: Date.now(),
      data: {
        turn: 1,
        step: 1,
        message: {
          id: `m-${sessionId}-${Math.random().toString(36).slice(2)}`,
          role: 'assistant',
          source: { kind: 'model', provider: 'test', model: 'test' },
          content: [{ type: 'text', text }],
        },
        stream: [],
      },
    })
  }

  start() {
    apply(this.ctx, {
      name: this.name,
      host: '127.0.0.1',
      port: this.port,
      ...(this.token ? { token: this.token } : {}),
      ...(this.options.tls ? { tls: true } : {}),
      ...(this.options.apkPath ? { apkPath: this.options.apkPath } : {}),
      ...(this.options.pairAddress ? { pairAddress: this.options.pairAddress } : {}),
      dataDir: this.dataDir,
      maxHistory: this.options.maxHistory || 100,
    })
  }

  dispose() {
    for (const cleanup of this.cleanups.reverse()) {
      try { cleanup() } catch {}
    }
    this.cleanups = []
  }

  stateFile() {
    return JSON.parse(readFileSync(join(this.dataDir, 'state.json'), 'utf8'))
  }

  async callRoute(path, { method = 'GET', body, raw = false } = {}) {
    const route = this.routes.get(path)
    if (!route) throw new Error(`route not registered: ${path}`)
    return new Promise((resolve, reject) => {
      const req = method === 'POST' && body !== undefined
        ? Readable.from([Buffer.from(JSON.stringify(body), 'utf8')])
        : Readable.from([])
      req.method = method
      req.url = path
      req.headers = { 'content-type': 'application/json' }
      let status = 200
      const res = {
        writableEnded: false,
        set statusCode(value) { status = value },
        get statusCode() { return status },
        setHeader() {},
        end(text) {
          this.writableEnded = true
          if (raw) {
            resolve({ status, body: String(text) })
            return
          }
          try { resolve({ status, body: JSON.parse(String(text)) }) } catch (error) { reject(error) }
        },
      }
      Promise.resolve(route.handler(req, res)).catch(reject)
    })
  }
}

function httpsHealth(port) {
  return new Promise((resolveHealth, rejectHealth) => {
    const req = httpsGet({ host: '127.0.0.1', port, path: '/health', rejectUnauthorized: false, timeout: 3000 }, (res) => {
      let body = ''
      res.setEncoding('utf8')
      res.on('data', (chunk) => { body += chunk })
      res.on('end', () => {
        try { resolveHealth({ status: res.statusCode, body: JSON.parse(body) }) } catch (error) { rejectHealth(error) }
      })
    })
    req.on('error', rejectHealth)
    req.on('timeout', () => req.destroy(new Error('timeout')))
  })
}

class TestClient {
  constructor(port, options = {}) {
    this.port = port
    this.ws = new WebSocket(options.url || `ws://127.0.0.1:${port}`, {
      rejectUnauthorized: options.rejectUnauthorized !== false,
    })
    this.queue = []
    this.all = []
    this.closed = false
    this.closeInfo = null
    this.ws.on('message', (data) => {
      let parsed
      try { parsed = JSON.parse(data.toString('utf8')) } catch { parsed = { raw: data.toString('utf8') } }
      this.queue.push(parsed)
      this.all.push(parsed)
    })
    this.ws.on('close', (code, reason) => {
      this.closed = true
      this.closeInfo = { code, reason: reason?.toString?.() || '' }
    })
  }

  static async open(port, options = {}) {
    const client = new TestClient(port, options)
    await once(client.ws, 'open')
    return client
  }

  send(obj) {
    this.ws.send(JSON.stringify(obj))
  }

  async next(predicate, timeout = 4000) {
    const started = Date.now()
    while (true) {
      const index = this.queue.findIndex(predicate)
      if (index >= 0) return this.queue.splice(index, 1)[0]
      if (this.closed) throw new Error(`socket closed while waiting (${JSON.stringify(this.closeInfo)})`)
      if (Date.now() - started > timeout) {
        throw new Error(`timed out waiting for message; queue=${JSON.stringify(this.queue).slice(0, 500)}`)
      }
      await new Promise((r) => setTimeout(r, 15))
    }
  }

  async waitClose(timeout = 3000) {
    const started = Date.now()
    while (!this.closed) {
      if (Date.now() - started > timeout) throw new Error('timed out waiting for close')
      await new Promise((r) => setTimeout(r, 10))
    }
    return this.closeInfo
  }

  close() {
    try { this.ws.close() } catch {}
  }
}

async function authenticate(client, token, extra = {}) {
  client.send({ type: 'auth', token, ...extra })
  const ok = await client.next((m) => m.type === 'auth_ok' || (m.type === 'error' && m.code?.startsWith('auth')))
  assert.equal(ok.type, 'auth_ok', `auth should succeed: ${JSON.stringify(ok)}`)
  return ok
}

async function sendAndExpect(client, id, text) {
  client.send({ type: 'send', id, text })
  const message = await client.next((m) => m.type === 'message' && m.clientMsgId === id)
  const ack = await client.next((m) => m.type === 'ack' && m.id === id)
  assert.equal(message.role, 'user')
  assert.equal(message.text, text)
  assert.equal(ack.seq, message.seq)
  return { message, ack }
}

test('auth, send, short replies, sync and desktop mirroring', async (t) => {
  const port = await freePort()
  const host = new FakeHost({ port, token: 'tok-alpha', name: '小肥鱼', replyDelays: [20, 15] })
  host.addAgent('session-a')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const unauth = await TestClient.open(port)
  unauth.send({ type: 'send', id: 'nope', text: '在吗' })
  const unauthError = await unauth.next((m) => m.type === 'error')
  assert.equal(unauthError.code, 'auth_required')
  await unauth.waitClose()

  const wrong = await TestClient.open(port)
  wrong.send({ type: 'auth', token: 'wrong-token' })
  const wrongError = await wrong.next((m) => m.type === 'error')
  assert.equal(wrongError.code, 'auth_failed')
  const wrongClose = await wrong.waitClose()
  assert.equal(wrongClose.code, 4001)

  const client = await TestClient.open(port)
  const authOk = await authenticate(client, 'tok-alpha', { clientId: 'app-one' })
  assert.equal(authOk.name, '小肥鱼')
  assert.equal(authOk.protocol, 1)
  const status = await client.next((m) => m.type === 'status')
  assert.equal(status.name, '小肥鱼')
  assert.equal(status.online, 1)
  assert.equal(status.generating, false)

  const { message: userMessage, ack } = await sendAndExpect(client, 'c1', '在吗')
  assert.equal(userMessage.seq, 1)
  assert.equal(userMessage.role, 'user')
  assert.equal(userMessage.clientMsgId, 'c1')
  assert.equal(userMessage.clientId, 'app-one')
  assert.equal(ack.seq, 1)

  const reply1 = await client.next((m) => m.type === 'message' && m.role === 'assistant')
  const reply2 = await client.next((m) => m.type === 'message' && m.role === 'assistant')
  assert.equal(reply1.text, '收到：在吗')
  assert.equal(reply2.text, '嗯嗯')
  assert.equal(reply1.seq + 1, reply2.seq)

  assert.equal(host.followups.length, 1)
  assert.equal(host.followups[0].sessionId, 'session-a')
  assert.equal(host.followups[0].message.source.kind, 'fishchat')
  assert.equal(host.followups[0].message.content[0].text, '在吗')

  // Only one persisted user message for the phone send; the session event echo is ignored.
  const synced = await (async () => {
    client.send({ type: 'sync', after: 1 })
    const msgs = []
    while (true) {
      const m = await client.next((x) => x.type === 'message' || x.type === 'sync_done')
      if (m.type === 'sync_done') break
      msgs.push(m)
    }
    return msgs
  })()
  assert.deepEqual(synced.map((m) => m.seq), [2, 3])
  assert.deepEqual(synced.map((m) => m.text), ['收到：在吗', '嗯嗯'])

  // Another phone gets the full history and can resume from any cursor.
  const second = await TestClient.open(port)
  await authenticate(second, 'tok-alpha', { clientId: 'app-two' })
  second.send({ type: 'sync', after: 0 })
  const history = []
  let done
  while (true) {
    const m = await second.next((x) => x.type === 'message' || x.type === 'sync_done')
    if (m.type === 'sync_done') { done = m; break }
    history.push(m)
  }
  assert.deepEqual(history.map((m) => m.seq), [1, 2, 3])
  assert.equal(history.filter((m) => m.role === 'user').length, 1)
  assert.equal(done.head, 3)
  assert.equal(done.count, 3)
  assert.equal(done.truncated, false)

  // Desktop user messages in the bound session are mirrored; other sources are not.
  host.emit('session/event', host.agents.get('session-a').session, {
    type: 'user/message',
    seq: 100,
    time: Date.now(),
    data: {
      id: 'desktop-1',
      role: 'user',
      source: { kind: 'user' },
      content: [{ type: 'text', text: '电脑上打的' }],
    },
  })
  const desktopMsg = await client.next((m) => m.type === 'message' && m.text === '电脑上打的')
  assert.equal(desktopMsg.role, 'user')
  host.emit('session/event', host.agents.get('session-a').session, {
    type: 'user/message',
    seq: 101,
    time: Date.now(),
    data: {
      id: 'runtime-1',
      role: 'user',
      source: { kind: 'runtime-context' },
      content: [{ type: 'text', text: '这是系统注入，不该出现' }],
    },
  })
  await new Promise((r) => setTimeout(r, 60))
  assert.equal(client.all.some((m) => m.text === '这是系统注入，不该出现'), false)

  // Empty and oversized sends are rejected without touching the session.
  client.send({ type: 'send', id: 'empty', text: '   ' })
  const emptyError = await client.next((m) => m.type === 'error' && m.id === 'empty')
  assert.equal(emptyError.code, 'empty_text')
  assert.equal(host.followups.length, 1)

  second.close()
  client.close()
})

test('reconnect catches up messages produced while offline', async (t) => {
  const port = await freePort()
  const host = new FakeHost({ port, token: 'tok-reconnect', replyDelays: [15, 10] })
  host.addAgent('session-r')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-reconnect', { clientId: 'phone' })
  await sendAndExpect(phone, 'r1', '第一句')
  const reply = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  const secondReply = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  const lastSeen = secondReply.seq
  assert.ok(reply.seq > 1)

  phone.close()
  await phone.waitClose()
  await new Promise((r) => setTimeout(r, 150))

  // The assistant keeps talking while the phone is offline (simulating a 30s
  // drop in a much shorter test). These messages must survive for sync.
  host.say('session-r', '你不在的时候说的第一句')
  host.say('session-r', '你不在的时候说的第二句')

  const reconnected = await TestClient.open(port)
  await authenticate(reconnected, 'tok-reconnect', { clientId: 'phone' })
  reconnected.send({ type: 'sync', after: lastSeen })
  const missed = []
  let done
  while (true) {
    const m = await reconnected.next((x) => (x.type === 'message' && x.seq > lastSeen) || x.type === 'sync_done')
    if (m.type === 'sync_done') { done = m; break }
    missed.push(m)
  }
  assert.deepEqual(missed.map((m) => m.text), ['你不在的时候说的第一句', '你不在的时候说的第二句'])
  assert.ok(done.head >= lastSeen + 2)
  assert.equal(done.truncated, false)
  reconnected.close()
})

test('history and generated token survive a plugin restart', async (t) => {
  const port = await freePort()
  const dataDir = mkdtempSync(join(tmpdir(), 'fishchat-persist-'))
  const first = new FakeHost({ port, name: '小肥鱼', dataDir, autoReply: true, replyDelays: [10, 10] })
  first.addAgent('session-p')
  first.start()
  await waitForHealth(port)
  const token = first.stateFile().token
  assert.ok(token && token.length >= 20)
  const c1 = await TestClient.open(port)
  await authenticate(c1, token, { clientId: 'persist-app' })
  await sendAndExpect(c1, 'p1', '要记住我')
  await c1.next((m) => m.type === 'message' && m.role === 'assistant')
  c1.close()
  await c1.waitClose()
  first.dispose()
  await new Promise((r) => setTimeout(r, 150))

  const second = new FakeHost({ port, name: '小肥鱼', dataDir })
  second.addAgent('session-p')
  second.start()
  t.after(() => second.dispose())
  await waitForHealth(port)
  assert.equal(second.stateFile().token, token)

  const c2 = await TestClient.open(port)
  await authenticate(c2, token, { clientId: 'persist-app' })
  c2.send({ type: 'sync', after: 0 })
  const history = []
  while (true) {
    const m = await c2.next((x) => x.type === 'message' || x.type === 'sync_done')
    if (m.type === 'sync_done') break
    history.push(m)
  }
  assert.equal(history[0].text, '要记住我')
  assert.ok(history.some((m) => m.role === 'assistant'))
  c2.close()
  rmSync(dataDir, { recursive: true, force: true })
})

test('two plugin instances stay isolated and follow the active session', async (t) => {
  const portA = await freePort()
  const portB = await freePort()
  const hostA = new FakeHost({ port: portA, name: '小肥鱼', token: 'tok-a' })
  const hostB = new FakeHost({ port: portB, name: '大肥鱼', token: 'tok-b' })
  hostA.addAgent('session-a1')
  hostB.addAgent('session-b1')
  hostA.start()
  hostB.start()
  t.after(() => { hostA.dispose(); hostB.dispose() })
  await waitForHealth(portA)
  await waitForHealth(portB)

  const a = await TestClient.open(portA)
  const b = await TestClient.open(portB)
  const authA = await authenticate(a, 'tok-a', { clientId: 'a-phone' })
  const authB = await authenticate(b, 'tok-b', { clientId: 'b-phone' })
  assert.equal(authA.name, '小肥鱼')
  assert.equal(authB.name, '大肥鱼')

  await sendAndExpect(a, 'a1', '找小肥鱼')
  await sendAndExpect(b, 'b1', '找大肥鱼')
  const replyA = await a.next((m) => m.type === 'message' && m.role === 'assistant')
  const replyB = await b.next((m) => m.type === 'message' && m.role === 'assistant')
  assert.equal(replyA.text, '收到：找小肥鱼')
  assert.equal(replyB.text, '收到：找大肥鱼')
  assert.equal(hostA.followups.length, 1)
  assert.equal(hostB.followups.length, 1)
  assert.equal(hostA.followups[0].message.content[0].text, '找小肥鱼')
  assert.equal(hostB.followups[0].message.content[0].text, '找大肥鱼')
  assert.equal(hostA.agents.has('session-b1'), false)

  // A token for the other computer must not work here.
  const cross = await TestClient.open(portA)
  cross.send({ type: 'auth', token: 'tok-b' })
  const crossError = await cross.next((m) => m.type === 'error')
  assert.equal(crossError.code, 'auth_failed')

  // Switching the desktop to another live session moves the phone there.
  const agentA2 = hostA.addAgent('session-a2')
  hostA.emit('session/event', agentA2.session, {
    type: 'user/message',
    seq: 1,
    time: Date.now(),
    data: { id: 'switch-1', role: 'user', source: { kind: 'user' }, content: [{ type: 'text', text: '换到这个会话' }] },
  })
  await a.next((m) => m.type === 'message' && m.text === '换到这个会话')
  await a.next((m) => m.type === 'status' && m.boundSession?.id === 'session-a2')
  await sendAndExpect(a, 'a2', '现在该去第二个会话')
  assert.equal(hostA.followups.at(-1).sessionId, 'session-a2')

  // Pinning a session keeps the phone on it even when another desktop session speaks.
  const pinned = await hostA.callRoute('/fishchat/config', {
    method: 'POST',
    body: { sessionId: 'session-a1' },
  })
  assert.equal(pinned.status, 200)
  assert.equal(pinned.body.boundSession.mode, 'fixed')
  assert.equal(pinned.body.boundSession.id, 'session-a1')
  hostA.emit('session/event', agentA2.session, {
    type: 'user/message',
    seq: 2,
    time: Date.now(),
    data: { id: 'switch-2', role: 'user', source: { kind: 'user' }, content: [{ type: 'text', text: '另一个会话又说话' }] },
  })
  await new Promise((r) => setTimeout(r, 30))
  await sendAndExpect(a, 'a3', '固定在第一个会话')
  assert.equal(hostA.followups.at(-1).sessionId, 'session-a1')

  a.close()
  b.close()
  cross.close()
})

test('TLS mode serves wss with a generated self-signed certificate', async (t) => {
  const port = await freePort()
  const host = new FakeHost({ port, token: 'tok-tls', tls: true, replyDelays: [10, 10] })
  host.addAgent('session-tls')
  host.start()
  t.after(() => host.dispose())

  let health = null
  const started = Date.now()
  while (Date.now() - started < 8000) {
    try {
      health = await httpsHealth(port)
      break
    } catch {
      await new Promise((r) => setTimeout(r, 100))
    }
  }
  assert.ok(health, 'HTTPS health endpoint should come up')
  assert.equal(health.status, 200)
  assert.equal(health.body.tls, true)
  assert.equal(health.body.scheme, 'wss')
  assert.ok(existsSync(join(host.dataDir, 'tls-cert.pem')))
  assert.ok(existsSync(join(host.dataDir, 'tls-key.pem')))

  const state = await host.callRoute('/fishchat/state')
  assert.equal(state.body.tls, true)
  assert.equal(state.body.tlsActive, true)
  assert.equal(state.body.scheme, 'wss')
  assert.ok(state.body.addresses.length > 0)
  assert.ok(state.body.addresses.every((address) => address.startsWith('wss://')))
  assert.ok(state.body.tlsFingerprint.length > 0)

  const phone = await TestClient.open(port, { url: `wss://127.0.0.1:${port}/`, rejectUnauthorized: false })
  const auth = await authenticate(phone, 'tok-tls', { clientId: 'tls-phone' })
  assert.equal(auth.name, '小肥鱼')
  await sendAndExpect(phone, 'tls-1', 'TLS 在吗')
  const replies = []
  replies.push(await phone.next((m) => m.type === 'message' && m.role === 'assistant'))
  replies.push(await phone.next((m) => m.type === 'message' && m.role === 'assistant'))
  assert.equal(replies[0].text, '收到：TLS 在吗')
  assert.equal(replies[1].text, '嗯嗯')
  phone.close()

  // The same port must not answer plaintext HTTP once TLS is on.
  await assert.rejects(() => fetch(`http://127.0.0.1:${port}/health`, { signal: AbortSignal.timeout(3000) }))
})

test('image messages become DSH image blocks and are synced', async (t) => {
  const port = await freePort()
  const host = new FakeHost({ port, token: 'tok-image', autoReply: false })
  host.addAgent('session-image')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const png = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII='
  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-image', { clientId: 'image-phone' })
  phone.send({ type: 'image', id: 'img-1', mime: 'image/png', name: 'dot.png', data: png })
  const message = await phone.next((m) => m.type === 'message' && m.clientMsgId === 'img-1')
  const ack = await phone.next((m) => m.type === 'ack' && m.id === 'img-1')
  assert.equal(message.role, 'user')
  assert.equal(message.kind, 'image')
  assert.equal(message.mediaType, 'image/png')
  assert.equal(message.name, 'dot.png')
  assert.equal(message.data, png)
  assert.equal(ack.seq, message.seq)

  assert.equal(host.followups.length, 1)
  const content = host.followups[0].message.content
  assert.ok(content.some((block) => block.type === 'image' && block.mediaType === 'image/png' && block.data === png))
  assert.ok(content.some((block) => block.type === 'text' && block.text.includes('图片')))

  const other = await TestClient.open(port)
  await authenticate(other, 'tok-image', { clientId: 'image-other' })
  other.send({ type: 'sync', after: 0 })
  const synced = await other.next((m) => m.type === 'message' && m.seq === message.seq)
  assert.equal(synced.kind, 'image')
  assert.equal(synced.data, png)

  phone.send({ type: 'image', id: 'img-bad', mime: 'text/plain', name: 'x.txt', data: png })
  const bad = await phone.next((m) => m.type === 'error' && m.id === 'img-bad')
  assert.equal(bad.code, 'bad_image_type')
  assert.equal(host.followups.length, 1)

  phone.close()
  other.close()
})

test('update info and APK download are authenticated', async (t) => {
  const port = await freePort()
  const temp = mkdtempSync(join(tmpdir(), 'fishchat-update-'))
  const apkBytes = Buffer.from('fishchat-update-apk-bytes')
  const apkPath = join(temp, 'app-debug.apk')
  writeFileSync(apkPath, apkBytes)
  writeFileSync(join(temp, 'output-metadata.json'), JSON.stringify({
    version: 3,
    elements: [{ versionCode: 7, versionName: '1.7.0', outputFile: 'app-debug.apk' }],
  }))
  const host = new FakeHost({ port, token: 'tok-update', apkPath })
  host.addAgent('session-update')
  host.start()
  t.after(() => {
    host.dispose()
    rmSync(temp, { recursive: true, force: true })
  })
  await waitForHealth(port)

  const noAuth = await fetch(`http://127.0.0.1:${port}/fishchat/update/info`)
  assert.equal(noAuth.status, 401)

  const headers = { authorization: 'Bearer tok-update' }
  const infoResponse = await fetch(`http://127.0.0.1:${port}/fishchat/update/info`, { headers })
  assert.equal(infoResponse.status, 200)
  const info = await infoResponse.json()
  assert.equal(info.available, true)
  assert.equal(info.versionCode, 7)
  assert.equal(info.versionName, '1.7.0')
  assert.equal(info.size, apkBytes.length)
  assert.equal(info.sha256, createHash('sha256').update(apkBytes).digest('hex'))

  const apkResponse = await fetch(`http://127.0.0.1:${port}/fishchat/update/app.apk`, { headers })
  assert.equal(apkResponse.status, 200)
  assert.equal(apkResponse.headers.get('content-type'), 'application/vnd.android.package-archive')
  assert.deepEqual(Buffer.from(await apkResponse.arrayBuffer()), apkBytes)

  const state = await host.callRoute('/fishchat/state')
  assert.equal(state.body.update.available, true)
  assert.equal(state.body.update.versionCode, 7)
})

test('pairing QR route uses the configured phone address, TLS scheme and token', async (t) => {
  const port = await freePort()
  const host = new FakeHost({ port, token: 'tok-qr', tls: true, pairAddress: 'frp-rib.com:14271' })
  host.addAgent('session-qr')
  host.start()
  t.after(() => host.dispose())

  const started = Date.now()
  let health = null
  while (Date.now() - started < 8000) {
    try {
      health = await httpsHealth(port)
      break
    } catch {
      await new Promise((r) => setTimeout(r, 100))
    }
  }
  assert.ok(health, 'TLS server should come up for the QR test')

  const state = await host.callRoute('/fishchat/state')
  assert.equal(state.body.pairAddress, 'wss://frp-rib.com:14271')
  assert.ok(state.body.pairUri.startsWith('fishchat://pair?'))
  assert.ok(state.body.pairUri.includes('token=tok-qr'))
  assert.ok(state.body.pairUri.includes('address=wss%3A%2F%2Ffrp-rib.com%3A14271'))
  assert.ok(state.body.qrKey.length > 0)

  const qr = await host.callRoute('/fishchat/qr.svg', { raw: true })
  assert.equal(qr.status, 200)
  assert.ok(qr.body.includes('<svg'))
  assert.ok(qr.body.includes('width:100%;height:auto'))
})

const ONE_PIXEL_PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', 'base64')

async function startImageServer(t) {
  const port = await freePort()
  const server = createHttpServer((req, res) => {
    res.writeHead(200, { 'content-type': 'image/png', 'content-length': ONE_PIXEL_PNG.length })
    res.end(ONE_PIXEL_PNG)
  })
  await new Promise((resolve) => server.listen(port, '127.0.0.1', resolve))
  t.after(() => new Promise((resolve) => server.close(resolve)))
  return port
}

test('assistant markdown image links become separate text and image messages', async (t) => {
  const port = await freePort()
  const imagePort = await startImageServer(t)
  const host = new FakeHost({ port, token: 'tok-markdown', autoReply: false })
  host.addAgent('session-markdown')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-markdown', { clientId: 'markdown-phone' })
  host.say('session-markdown', `看看这个：\n\n![猫咪探头](http://127.0.0.1:${imagePort}/sticker.png)`)
  const textMessage = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  const imageMessage = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  assert.equal(textMessage.text, '看看这个：')
  assert.equal(textMessage.kind, undefined)
  assert.equal(imageMessage.kind, 'image')
  assert.equal(imageMessage.mediaType, 'image/png')
  assert.equal(imageMessage.text, '猫咪探头')
  assert.equal(imageMessage.caption, undefined)
  assert.equal(imageMessage.data, ONE_PIXEL_PNG.toString('base64'))
  assert.equal(textMessage.seq + 1, imageMessage.seq)
  phone.close()
})

test('assistant text and multiple images are split, image-only messages stay image-only', async (t) => {
  const port = await freePort()
  const imagePort = await startImageServer(t)
  const host = new FakeHost({ port, token: 'tok-split', autoReply: false })
  host.addAgent('session-split')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-split', { clientId: 'split-phone' })
  host.say('session-split', `前面说一句：\n\n![图一](http://127.0.0.1:${imagePort}/a.png)\n![图二](http://127.0.0.1:${imagePort}/b.png)`)
  const text = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  const image1 = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  const image2 = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  assert.equal(text.text, '前面说一句：')
  assert.equal(text.kind, undefined)
  assert.equal(image1.kind, 'image')
  assert.equal(image2.kind, 'image')
  assert.equal(image1.text, '图一')
  assert.equal(image2.text, '图二')
  assert.equal(image1.caption, undefined)
  assert.equal(image2.caption, undefined)
  assert.deepEqual([text.seq, image1.seq, image2.seq], [1, 2, 3])

  host.say('session-split', `![只有图](http://127.0.0.1:${imagePort}/c.png)`)
  const onlyImage = await phone.next((m) => m.type === 'message' && m.role === 'assistant')
  assert.equal(onlyImage.kind, 'image')
  assert.equal(onlyImage.text, '只有图')
  assert.equal(onlyImage.caption, undefined)
  assert.equal(onlyImage.seq, 4)
  await new Promise((r) => setTimeout(r, 120))
  const assistantMessages = phone.all.filter((m) => m.type === 'message' && m.role === 'assistant')
  assert.equal(assistantMessages.length, 4)
  phone.close()
})

test('old history markdown image messages are migrated into text plus image', async (t) => {
  const port = await freePort()
  const imagePort = await startImageServer(t)
  const dataDir = mkdtempSync(join(tmpdir(), 'fishchat-migrate-'))
  writeFileSync(join(dataDir, 'messages.jsonl'), JSON.stringify({
    seq: 1,
    role: 'assistant',
    text: `发啦 🐟 看看能不能显示出来：\n\n![猫咪探头](http://127.0.0.1:${imagePort}/sticker.png)`,
    ts: Date.now(),
  }) + '\n')
  const host = new FakeHost({ port, token: 'tok-migrate', autoReply: false, dataDir })
  host.addAgent('session-migrate')
  host.start()
  t.after(() => {
    host.dispose()
    rmSync(dataDir, { recursive: true, force: true })
  })
  await waitForHealth(port)

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-migrate', { clientId: 'migrate-phone' })
  phone.send({ type: 'sync', after: 1 })
  const migratedImage = await phone.next((m) => m.type === 'message' && m.seq === 2 && m.kind === 'image')
  const migratedText = await phone.next((m) => m.type === 'message' && m.seq === 1 && m.role === 'assistant' && m.migrated === true)
  assert.equal(migratedImage.mediaType, 'image/png')
  assert.equal(migratedImage.text, '猫咪探头')
  assert.equal(migratedImage.caption, undefined)
  assert.equal(migratedImage.data, ONE_PIXEL_PNG.toString('base64'))
  assert.equal(migratedText.text, '发啦 🐟 看看能不能显示出来：')
  assert.equal(migratedText.kind, undefined)
  phone.close()
})

test('legacy image messages with caption still load from history', async (t) => {
  const port = await freePort()
  const dataDir = mkdtempSync(join(tmpdir(), 'fishchat-legacy-'))
  const png = ONE_PIXEL_PNG.toString('base64')
  writeFileSync(join(dataDir, 'messages.jsonl'), JSON.stringify({
    seq: 1,
    role: 'assistant',
    text: '旧图片',
    kind: 'image',
    mediaType: 'image/png',
    name: 'old.png',
    caption: '旧的说明文字',
    data: png,
    ts: Date.now(),
  }) + '\n')
  const host = new FakeHost({ port, token: 'tok-legacy', autoReply: false, dataDir })
  host.addAgent('session-legacy')
  host.start()
  t.after(() => {
    host.dispose()
    rmSync(dataDir, { recursive: true, force: true })
  })
  await waitForHealth(port)

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-legacy', { clientId: 'legacy-phone' })
  phone.send({ type: 'sync', after: 0 })
  const loaded = await phone.next((m) => m.type === 'message' && m.seq === 1)
  assert.equal(loaded.kind, 'image')
  assert.equal(loaded.text, '旧图片')
  assert.equal(loaded.caption, '旧的说明文字')
  assert.equal(loaded.data, png)
  phone.close()
})

test('rapid short messages are all forwarded in order', async (t) => {
  const port = await freePort()
  const host = new FakeHost({ port, token: 'tok-burst', autoReply: false })
  host.addAgent('session-burst')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-burst', { clientId: 'burst-phone' })
  const texts = ['一', '二', '三', '四', '五']
  for (let i = 0; i < texts.length; i++) {
    phone.send({ type: 'send', id: `burst-${i}`, text: texts[i] })
  }
  const messages = []
  for (let i = 0; i < texts.length; i++) {
    messages.push(await phone.next((m) => m.type === 'message' && m.role === 'user'))
  }
  for (let i = 0; i < texts.length; i++) {
    const ack = await phone.next((m) => m.type === 'ack')
    assert.equal(ack.id, `burst-${i}`)
  }
  assert.deepEqual(messages.map((m) => m.text), texts)
  assert.deepEqual(messages.map((m) => m.seq), [1, 2, 3, 4, 5])
  assert.deepEqual(host.followups.map((x) => x.message.content[0].text), texts)
  phone.close()
})

test('settings routes expose state, restart on port change and reset token', async (t) => {
  const port = await freePort()
  const nextPort = await freePort()
  const host = new FakeHost({ port, token: 'tok-settings', name: '小肥鱼' })
  host.addAgent('session-s')
  host.start()
  t.after(() => host.dispose())
  await waitForHealth(port)

  const state = await host.callRoute('/fishchat/state')
  assert.equal(state.status, 200)
  assert.equal(state.body.ok, true)
  assert.equal(state.body.token, 'tok-settings')
  assert.equal(state.body.host, '127.0.0.1')
  assert.equal(state.body.port, port)
  assert.equal(state.body.listening, true)
  assert.equal(state.body.boundSession.id, 'session-s')
  assert.equal(state.body.boundSession.mode, 'auto')
  assert.ok(Array.isArray(state.body.addresses))
  assert.ok(state.body.addresses.includes(`ws://127.0.0.1:${port}`))

  const sessions = await host.callRoute('/fishchat/sessions')
  assert.equal(sessions.status, 200)
  assert.equal(sessions.body.ok, true)
  const listed = sessions.body.sessions.find((item) => item.id === 'session-s')
  assert.ok(listed, 'live agent session should be listed')
  assert.equal(listed.title, '测试会话')
  assert.equal(listed.alive, true)
  assert.equal(sessions.body.sessionId, '')

  const phone = await TestClient.open(port)
  await authenticate(phone, 'tok-settings', { clientId: 'settings-phone' })

  const saved = await host.callRoute('/fishchat/config', {
    method: 'POST',
    body: { name: '小肥鱼改', host: '127.0.0.1', port: nextPort, sessionId: '', maxHistory: 50 },
  })
  assert.equal(saved.status, 200)
  assert.equal(saved.body.ok, true)
  assert.equal(saved.body.name, '小肥鱼改')
  assert.equal(saved.body.port, nextPort)
  assert.equal(saved.body.maxHistory, 50)
  // Restart closes the old listener and phone socket.
  const oldClosed = await phone.waitClose()
  assert.ok(oldClosed)
  await waitForHealth(nextPort)
  const resaved = await host.callRoute('/fishchat/state')
  assert.equal(resaved.body.listening, true)
  assert.equal(resaved.body.port, nextPort)

  const afterRestart = await TestClient.open(nextPort)
  const authAfter = await authenticate(afterRestart, 'tok-settings', { clientId: 'settings-phone' })
  assert.equal(authAfter.name, '小肥鱼改')

  const reset = await host.callRoute('/fishchat/reset-token', { method: 'POST' })
  assert.equal(reset.status, 200)
  assert.equal(reset.body.ok, true)
  assert.notEqual(reset.body.token, 'tok-settings')
  assert.ok(reset.body.token.length >= 20)
  const resetClose = await afterRestart.waitClose()
  assert.equal(resetClose.code, 4001)

  const oldToken = await TestClient.open(nextPort)
  oldToken.send({ type: 'auth', token: 'tok-settings' })
  const oldAuthError = await oldToken.next((m) => m.type === 'error')
  assert.equal(oldAuthError.code, 'auth_failed')
  await oldToken.waitClose()

  const fresh = await TestClient.open(nextPort)
  await authenticate(fresh, reset.body.token, { clientId: 'settings-phone' })
  fresh.close()
})
