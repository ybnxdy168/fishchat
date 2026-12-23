import { createServer } from 'node:http'
import { createServer as createHttpsServer } from 'node:https'
import {
  appendFileSync, chmodSync, createReadStream, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, statSync, writeFileSync,
} from 'node:fs'
import { execFileSync } from 'node:child_process'
import { basename, dirname, join, resolve } from 'node:path'
import { homedir, networkInterfaces } from 'node:os'
import { createHash, randomBytes, randomUUID, timingSafeEqual, X509Certificate } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
import { WebSocketServer, WebSocket } from './vendor/ws/wrapper.mjs'

const require = createRequire(import.meta.url)
const qrcode = require('./vendor/qrcode.cjs')

export const name = 'fishchat'
export const version = '1.2.0'
export const PROTOCOL = 1

const PACKAGE_ROOT = dirname(fileURLToPath(import.meta.url))
const DSH_HOME = process.env.DSH_HOME || join(homedir(), '.dsh')
const DEFAULT_NAME = '小肥鱼'
const DEFAULT_HOST = '127.0.0.1'
const DEFAULT_PORT = 8765
const MAX_TEXT = 8000
const MAX_IMAGE_BYTES = 2 * 1024 * 1024
const MAX_IMAGE_MESSAGES_WITH_DATA = 20
const MAX_FILE_BYTES = 5 * 1024 * 1024
const MAX_FILE_MESSAGES_WITH_DATA = 10
const ALLOWED_IMAGE_TYPES = new Set(['image/png', 'image/jpeg', 'image/webp', 'image/gif'])
const FILE_MIME_BY_EXT = {
  md: 'text/markdown',
  txt: 'text/plain',
  pdf: 'application/pdf',
  doc: 'application/msword',
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  xls: 'application/vnd.ms-excel',
  xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  ppt: 'application/vnd.ms-powerpoint',
  pptx: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  csv: 'text/csv',
  json: 'application/json',
  zip: 'application/zip',
}

function mimeForFileName(name) {
  const ext = String(name || '').split('.').pop().toLowerCase()
  return FILE_MIME_BY_EXT[ext] || 'application/octet-stream'
}

function safeFileName(value, fallback = 'fishchat-file') {
  const text = String(value == null ? '' : value).replace(/[\\/:*?"<>|\u0000-\u001f]/g, '_').trim()
  return text.slice(0, 120) || fallback
}
const AUTH_TIMEOUT_MS = 10_000
const HEARTBEAT_MS = 30_000

function cleanText(value, fallback = '') {
  const text = value == null ? '' : String(value).trim()
  return text || fallback
}

function toPort(value, fallback = DEFAULT_PORT) {
  const n = Number(value)
  return Number.isInteger(n) && n >= 1 && n <= 65535 ? n : fallback
}

function clamp(n, min, max) {
  const value = Number.isFinite(n) ? Math.trunc(n) : min
  return Math.max(min, Math.min(max, value))
}

function toBool(value, fallback = false) {
  if (typeof value === 'boolean') return value
  if (typeof value === 'number') return value !== 0
  if (typeof value === 'string') {
    const text = value.trim().toLowerCase()
    if (['true', '1', 'on', 'yes'].includes(text)) return true
    if (['false', '0', 'off', 'no'].includes(text)) return false
  }
  return fallback
}

function findOpenssl() {
  const candidates = []
  if (process.env.FISHCHAT_OPENSSL) candidates.push(process.env.FISHCHAT_OPENSSL)
  candidates.push('openssl')
  if (process.platform === 'win32') {
    candidates.push(
      'C:\\Program Files\\Git\\usr\\bin\\openssl.exe',
      'C:\\Program Files\\Git\\mingw64\\bin\\openssl.exe',
    )
  }
  for (const command of candidates) {
    try {
      execFileSync(command, ['version'], { stdio: 'ignore', timeout: 5000, windowsHide: true })
      return command
    } catch {}
  }
  return null
}

function expandHome(path) {
  if (path === '~') return homedir()
  if (path.startsWith('~/') || path.startsWith('~\\')) return join(homedir(), path.slice(2))
  return path
}

function normId(id) {
  const text = id == null ? '' : String(id)
  return text.startsWith('session-') ? text.slice('session-'.length) : text
}

function sameSession(a, b) {
  const x = normId(a)
  const y = normId(b)
  return x !== '' && x === y
}

function safeEqual(a, b) {
  const left = Buffer.from(String(a ?? ''), 'utf8')
  const right = Buffer.from(String(b ?? ''), 'utf8')
  if (left.length !== right.length) return false
  try {
    return timingSafeEqual(left, right)
  } catch {
    return false
  }
}

function makeToken() {
  return randomBytes(24).toString('base64url')
}

function bearerToken(req) {
  const header = String(req.headers?.authorization || '')
  const match = /^Bearer\s+(.+)$/i.exec(header)
  return match ? match[1].trim() : ''
}

function textBlocks(message) {
  const content = message && message.content
  if (typeof content === 'string') return content.trim() ? [content] : []
  if (!Array.isArray(content)) return []
  const out = []
  for (const block of content) {
    if (typeof block === 'string') {
      if (block.trim()) out.push(block)
      continue
    }
    if (block && block.type === 'text' && typeof block.text === 'string' && block.text.trim()) {
      out.push(block.text)
    }
  }
  return out
}

function extractText(message) {
  return textBlocks(message).join('\n').trim()
}

function splitMarkdownImages(text) {
  const source = String(text || '')
  const regex = /!\[([^\]]*)\]\((https?:\/\/[^)\s]+)\)/g
  const parts = []
  let last = 0
  let match
  while ((match = regex.exec(source)) !== null) {
    if (match.index > last) {
      parts.push({ type: 'text', text: source.slice(last, match.index) })
    }
    parts.push({ type: 'image', alt: match[1] || '', url: match[2] })
    last = regex.lastIndex
  }
  if (last < source.length) {
    parts.push({ type: 'text', text: source.slice(last) })
  }
  return parts
}

async function readLimitedResponse(response, limit) {
  if (!response.body || typeof response.body.getReader !== 'function') {
    const buffer = Buffer.from(await response.arrayBuffer())
    return buffer.length <= limit ? buffer : null
  }
  const reader = response.body.getReader()
  const chunks = []
  let total = 0
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      if (!value) continue
      total += value.byteLength
      if (total > limit) {
        try { await reader.cancel() } catch {}
        return null
      }
      chunks.push(Buffer.from(value))
    }
  } finally {
    try { reader.releaseLock() } catch {}
  }
  return Buffer.concat(chunks)
}

async function fetchImageForChat(url, alt) {
  try {
    const parsed = new URL(url)
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null
    if (parsed.username || parsed.password) return null
    const response = await fetch(parsed, {
      signal: AbortSignal.timeout(10000),
      redirect: 'follow',
    })
    if (!response.ok) return null
    const mediaType = String(response.headers.get('content-type') || '').split(';')[0].trim().toLowerCase()
    if (!ALLOWED_IMAGE_TYPES.has(mediaType)) return null
    const declaredLength = Number(response.headers.get('content-length'))
    if (Number.isFinite(declaredLength) && declaredLength > MAX_IMAGE_BYTES) return null
    const bytes = await readLimitedResponse(response, MAX_IMAGE_BYTES)
    if (!bytes || bytes.length === 0) return null
    return {
      data: bytes.toString('base64'),
      mediaType,
      name: cleanText(alt, 'image').slice(0, 120),
    }
  } catch {
    return null
  }
}

function sendJson(res, value, status = 200) {
  try {
    if (res.writableEnded) return
    res.statusCode = status
    res.setHeader('content-type', 'application/json; charset=utf-8')
    res.setHeader('cache-control', 'no-store')
    res.end(JSON.stringify(value))
  } catch {
    // The browser may have gone away; nothing useful to do.
  }
}

async function readJsonBody(req, limit = 64 * 1024) {
  return new Promise((resolveBody, rejectBody) => {
    const chunks = []
    let size = 0
    req.on('data', (chunk) => {
      size += chunk.length
      if (size > limit) {
        rejectBody(new Error('request body too large'))
        try { req.destroy() } catch {}
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => {
      const text = Buffer.concat(chunks).toString('utf8').trim()
      if (!text) return resolveBody({})
      try {
        const value = JSON.parse(text)
        resolveBody(value && typeof value === 'object' ? value : {})
      } catch {
        rejectBody(new Error('invalid JSON body'))
      }
    })
    req.on('error', rejectBody)
  })
}

/**
 * FishChat host service.
 *
 * It owns one WebSocket listener and bridges that listener to the DSH session
 * the user is currently talking in. The phone app and the desktop share one
 * ordered history, so a dropped phone connection can resume with `sync`.
 */
export function apply(ctx, config = {}) {
  const rawConfig = config && typeof config === 'object' ? config : {}
  const dataDir = resolve(expandHome(cleanText(rawConfig.dataDir, join(DSH_HOME, 'fishchat'))))
  const statePath = join(dataDir, 'state.json')
  const messagePath = join(dataDir, 'messages.jsonl')
  const filesDir = join(dataDir, 'files')
  const tlsCertPath = join(dataDir, 'tls-cert.pem')
  const tlsKeyPath = join(dataDir, 'tls-key.pem')

  const logs = []
  const log = (message) => {
    const line = `[${new Date().toISOString()}] ${String(message)}`
    logs.push(line)
    if (logs.length > 200) logs.shift()
    try { console.log('[fishchat]', String(message)) } catch {}
  }

  let state = { token: '', overrides: {}, lastSeq: 0 }
  let loadedFromDisk = false

  try {
    mkdirSync(dataDir, { recursive: true })
    if (existsSync(statePath)) {
      const parsed = JSON.parse(readFileSync(statePath, 'utf8'))
      if (parsed && typeof parsed === 'object') {
        state = {
          token: typeof parsed.token === 'string' ? parsed.token : '',
          overrides: parsed.overrides && typeof parsed.overrides === 'object' ? parsed.overrides : {},
          lastSeq: Number.isFinite(Number(parsed.lastSeq)) ? Math.max(0, Math.trunc(Number(parsed.lastSeq))) : 0,
        }
      }
    }
    loadedFromDisk = true
  } catch (error) {
    log(`读取状态失败（将使用内存状态）：${error?.message || error}`)
  }

  if (!state.token) {
    state.token = cleanText(rawConfig.token, makeToken())
  }
  if (!state.token) state.token = makeToken()

  function saveState() {
    if (!loadedFromDisk) return
    try {
      mkdirSync(dataDir, { recursive: true })
      const temp = `${statePath}.${process.pid}.tmp`
      writeFileSync(temp, JSON.stringify(state, null, 2), 'utf8')
      try { renameSync(temp, statePath) } catch { writeFileSync(statePath, JSON.stringify(state, null, 2), 'utf8') }
      if (process.platform !== 'win32') {
        try { chmodSync(statePath, 0o600) } catch {}
      }
    } catch (error) {
      log(`保存状态失败：${error?.message || error}`)
    }
  }

  saveState()

  function ensureTlsMaterial() {
    try {
      if (!existsSync(tlsCertPath) || !existsSync(tlsKeyPath)) {
        const openssl = findOpenssl()
        if (!openssl) {
          throw new Error('找不到 openssl，无法生成自签证书')
        }
        mkdirSync(dataDir, { recursive: true })
        execFileSync(openssl, [
          'req', '-x509', '-newkey', 'rsa:2048', '-sha256', '-nodes', '-days', '3650',
          '-keyout', tlsKeyPath,
          '-out', tlsCertPath,
          '-subj', '/CN=FishChat',
          '-addext', 'subjectAltName=DNS:localhost,IP:127.0.0.1',
        ], { stdio: 'ignore', timeout: 30000, windowsHide: true })
        if (process.platform !== 'win32') {
          try { chmodSync(tlsKeyPath, 0o600) } catch {}
        }
        log('已生成自签 TLS 证书（tls-cert.pem / tls-key.pem）')
      }
      const cert = readFileSync(tlsCertPath)
      const key = readFileSync(tlsKeyPath)
      let fingerprint = ''
      try { fingerprint = new X509Certificate(cert).fingerprint256 } catch {}
      return { cert, key, fingerprint }
    } catch (error) {
      log(`TLS 证书准备失败：${error?.message || error}`)
      return null
    }
  }

  function settings() {
    const override = state.overrides || {}
    const name = cleanText(override.name, cleanText(rawConfig.name, DEFAULT_NAME)).slice(0, 40) || DEFAULT_NAME
    const host = cleanText(override.host, cleanText(rawConfig.host, DEFAULT_HOST)) || DEFAULT_HOST
    const port = toPort(override.port ?? rawConfig.port, DEFAULT_PORT)
    const sessionId = cleanText(override.sessionId, cleanText(rawConfig.sessionId, ''))
    const maxHistory = clamp(Number(override.maxHistory ?? rawConfig.maxHistory ?? 500), 20, 5000)
    const tls = toBool(override.tls, toBool(rawConfig.tls, false))
    const apkPath = cleanText(override.apkPath, cleanText(rawConfig.apkPath, ''))
    const apkVersionCode = Number(override.apkVersionCode ?? rawConfig.apkVersionCode ?? 0) || 0
    const apkVersionName = cleanText(override.apkVersionName, cleanText(rawConfig.apkVersionName, ''))
    const pairAddress = cleanText(override.pairAddress, cleanText(rawConfig.pairAddress, ''))
    const diaryCandidate = cleanText(override.diaryDir, cleanText(rawConfig.diaryDir, ''))
      || [join(process.cwd(), '日记'), 'D:/dsh-workspace/日记'].find((p) => existsSync(p))
      || join(process.cwd(), '日记')
    return { name, host, port, sessionId, maxHistory, tls, apkPath, apkVersionCode, apkVersionName, pairAddress, diaryDir: resolve(expandHome(diaryCandidate)) }
  }

  let current = settings()
  const messages = []
  let seq = state.lastSeq
  let diskLines = 0
  let updateCache = { key: '', info: null }

  function localDateString(date = new Date()) {
    const y = date.getFullYear()
    const m = String(date.getMonth() + 1).padStart(2, '0')
    const d = String(date.getDate()).padStart(2, '0')
    return `${y}-${m}-${d}`
  }

  // Shared diary: every `YYYY-MM.md` in the diary folder, each `## MM-DD ...`
  // heading is one entry. Both fish (and the phone) read this same folder.
  function readDiaryEntries() {
    const dir = current.diaryDir
    const entries = []
    if (!dir || !existsSync(dir)) return entries
    let names = []
    try {
      names = readdirSync(dir).filter((name) => /^\d{4}-\d{2}\.md$/.test(name)).sort()
    } catch {
      return entries
    }
    for (const name of names) {
      const month = name.slice(0, 7)
      let content = ''
      try {
        content = readFileSync(join(dir, name), 'utf8')
      } catch {
        continue
      }
      // Strip a BOM so the first heading still matches.
      if (content.charCodeAt(0) === 0xfeff) content = content.slice(1)
      let currentEntry = null
      let index = 0
      for (const line of content.split(/\r?\n/)) {
        const match = /^##\s+(?:(\d{4})-)?(\d{2})-(\d{2})\s*(.*)$/.exec(line)
        if (match) {
          if (currentEntry) entries.push(currentEntry)
          index += 1
          currentEntry = {
            id: `${month}:${match[2]}-${match[3]}:${index}`,
            date: `${month.slice(0, 4)}-${match[2]}-${match[3]}`,
            month,
            heading: String(match[4] || '').trim(),
            content: '',
          }
        } else if (currentEntry) {
          currentEntry.content += line + '\n'
        }
      }
      if (currentEntry) entries.push(currentEntry)
    }
    for (const entry of entries) entry.content = entry.content.trim()
    entries.sort((a, b) => b.date.localeCompare(a.date) || b.id.localeCompare(a.id))
    return entries
  }

  function getUpdateInfo() {
    const configured = cleanText(current.apkPath, '')
    if (!configured) return { available: false, message: '电脑端还没有配置安卓更新包' }
    const apkPath = resolve(expandHome(configured))
    if (!existsSync(apkPath)) return { available: false, message: `更新包文件不存在：${apkPath}` }
    let stat
    try {
      stat = statSync(apkPath)
    } catch (error) {
      return { available: false, message: `读取更新包失败：${error?.message || error}` }
    }
    if (!stat.isFile()) return { available: false, message: '更新包路径不是文件' }
    const cacheKey = `${apkPath}|${stat.mtimeMs}|${stat.size}`
    if (updateCache.key === cacheKey && updateCache.info) return updateCache.info

    let versionCode = 0
    let versionName = ''
    try {
      const metaPath = join(dirname(apkPath), 'output-metadata.json')
      if (existsSync(metaPath)) {
        const meta = JSON.parse(readFileSync(metaPath, 'utf8'))
        const elements = Array.isArray(meta.elements) ? meta.elements : []
        const element = elements.find((item) => item && item.outputFile === basename(apkPath)) || elements[0]
        if (element) {
          versionCode = Number(element.versionCode) || 0
          versionName = cleanText(element.versionName, '')
        }
      }
    } catch {
      // Fall back to explicit config below.
    }
    if (!versionCode) versionCode = Number(current.apkVersionCode) || 0
    if (!versionName) versionName = current.apkVersionName || ''
    if (!versionCode) {
      const fallback = { available: false, message: '更新包缺少版本信息：需要同目录 output-metadata.json 或配置 apkVersionCode' }
      updateCache = { key: cacheKey, info: fallback }
      return fallback
    }

    let sha256 = ''
    try {
      sha256 = createHash('sha256').update(readFileSync(apkPath)).digest('hex')
    } catch (error) {
      const fallback = { available: false, message: `计算更新包校验值失败：${error?.message || error}` }
      updateCache = { key: cacheKey, info: fallback }
      return fallback
    }

    const info = {
      available: true,
      path: apkPath,
      fileName: basename(apkPath),
      size: stat.size,
      versionCode,
      versionName,
      sha256,
    }
    updateCache = { key: cacheKey, info }
    return info
  }

  function compactMessages() {
    try {
      const keep = messages.map((m) => JSON.stringify(m)).join('\n')
      const temp = `${messagePath}.${process.pid}.tmp`
      writeFileSync(temp, keep ? keep + '\n' : '', 'utf8')
      try { renameSync(temp, messagePath) } catch { writeFileSync(messagePath, keep ? keep + '\n' : '', 'utf8') }
      diskLines = messages.length
    } catch (error) {
      log(`压缩历史失败：${error?.message || error}`)
    }
  }

  function loadMessages() {
    messages.length = 0
    if (!existsSync(messagePath)) return
    try {
      const lines = readFileSync(messagePath, 'utf8').split(/\r?\n/).filter(Boolean)
      diskLines = lines.length
      const parsed = []
      for (const line of lines.slice(-Math.max(current.maxHistory * 4, 1000))) {
        try {
          const m = JSON.parse(line)
          if (m && Number.isFinite(Number(m.seq)) && (m.role === 'user' || m.role === 'assistant') && (typeof m.text === 'string' || m.kind === 'image' || m.kind === 'file')) {
            const mediaKind = m.kind === 'image' ? 'image' : (m.kind === 'file' ? 'file' : '')
            const mediaType = mediaKind === 'image'
              ? (ALLOWED_IMAGE_TYPES.has(String(m.mediaType || '')) ? String(m.mediaType) : '')
              : (mediaKind === 'file' && m.mediaType ? String(m.mediaType).slice(0, 120) : '')
            parsed.push({
              seq: Math.trunc(Number(m.seq)),
              role: m.role,
              text: typeof m.text === 'string'
                ? m.text
                : (mediaKind === 'image' ? '[图片]' : (typeof m.name === 'string' && m.name ? m.name : '[文件]')),
              ts: Number.isFinite(Number(m.ts)) ? Number(m.ts) : Date.now(),
              ...(typeof m.clientId === 'string' && m.clientId ? { clientId: m.clientId } : {}),
              ...(typeof m.clientMsgId === 'string' && m.clientMsgId ? { clientMsgId: m.clientMsgId } : {}),
              ...(mediaKind ? { kind: mediaKind } : {}),
              ...(mediaType ? { mediaType } : {}),
              ...(mediaKind && typeof m.name === 'string' && m.name ? { name: m.name.slice(0, 120) } : {}),
              ...(mediaKind && typeof m.caption === 'string' && m.caption ? { caption: m.caption.slice(0, 2000) } : {}),
              ...(mediaKind && typeof m.data === 'string' && m.data ? { data: m.data } : {}),
              ...(m.migrated === true ? { migrated: true } : {}),
            })
          }
        } catch {
          // Skip a torn line instead of losing the whole history.
        }
      }
      parsed.sort((a, b) => a.seq - b.seq)
      for (const m of parsed) if (m.seq > seq) seq = m.seq
      messages.push(...parsed.slice(-current.maxHistory))
      if (parsed.length > current.maxHistory) {
        // The file still holds the old tail; compact it now so a restart cannot
        // enlarge the retained set again.
        compactMessages()
      }
    } catch (error) {
      log(`读取历史失败：${error?.message || error}`)
    }
  }

  loadMessages()
  pruneImageData()
  if (state.lastSeq !== seq) {
    state.lastSeq = seq
    saveState()
  }

  function rememberLastSeq() {
    if (state.lastSeq !== seq) {
      state.lastSeq = seq
      saveState()
    }
  }

  function appendMessage(role, text, extra = {}) {
    const msg = {
      seq: ++seq,
      role,
      text,
      ts: Date.now(),
      ...(extra.clientId ? { clientId: extra.clientId } : {}),
      ...(extra.clientMsgId ? { clientMsgId: extra.clientMsgId } : {}),
      ...(extra.kind === 'image' || extra.kind === 'file' ? { kind: extra.kind } : {}),
      ...(extra.mediaType ? { mediaType: extra.mediaType } : {}),
      ...(extra.name ? { name: String(extra.name).slice(0, 120) } : {}),
      ...(extra.caption ? { caption: String(extra.caption).slice(0, 2000) } : {}),
      ...(extra.data ? { data: extra.data } : {}),
    }
    messages.push(msg)
    if (messages.length > current.maxHistory) {
      messages.splice(0, messages.length - current.maxHistory)
    }
    try {
      appendFileSync(messagePath, JSON.stringify(msg) + '\n', 'utf8')
      diskLines += 1
    } catch (error) {
      log(`写历史失败：${error?.message || error}`)
    }
    rememberLastSeq()
    if ((msg.kind === 'image' || msg.kind === 'file') && msg.data) pruneImageData()
    if (diskLines > Math.max(current.maxHistory * 3, 500)) compactMessages()
    return msg
  }

  function pruneImageData() {
    let keptImages = 0
    let keptFiles = 0
    let changed = false
    for (let i = messages.length - 1; i >= 0; i--) {
      const m = messages[i]
      if ((m.kind !== 'image' && m.kind !== 'file') || typeof m.data !== 'string' || !m.data) continue
      if (m.kind === 'image') {
        keptImages += 1
        if (keptImages <= MAX_IMAGE_MESSAGES_WITH_DATA) continue
      } else {
        keptFiles += 1
        if (keptFiles <= MAX_FILE_MESSAGES_WITH_DATA) continue
      }
      const trimmed = { ...m }
      delete trimmed.data
      if (!trimmed.text) trimmed.text = m.kind === 'image' ? '[图片]' : `[文件] ${m.name || ''}`.trim()
      messages[i] = trimmed
      changed = true
    }
    if (changed) compactMessages()
  }

  /**
   * Assistant text may link to a local file (for example a generated report):
   * `[报告.docx](D:\...)`. Such links become real file messages on the phone;
   * everything else stays plain text.
   */
  async function emitAssistantText(source) {
    const linkPattern = /\[([^\]\n]*)\]\(([^)\n]+)\)/g
    let cursor = 0
    let emitted = false
    const flush = (text) => {
      const cleaned = text.trim()
      if (!cleaned) return
      emitted = true
      const stored = appendMessage('assistant', cleaned)
      broadcast({ type: 'message', ...stored })
    }
    for (const match of source.matchAll(linkPattern)) {
      const target = String(match[2] || '').trim().replace(/^<|>$/g, '')
      let path = null
      if (target.startsWith('file://')) {
        try { path = fileURLToPath(target) } catch { path = null }
      } else if (/^[A-Za-z]:[\\/]/.test(target) || target.startsWith('\\\\')) {
        path = target
      }
      let size = 0
      if (path) {
        try {
          const stat = statSync(path)
          if (stat.isFile() && stat.size > 0 && stat.size <= MAX_FILE_BYTES) size = stat.size
          else path = null
        } catch {
          path = null
        }
      }
      if (!path) continue
      const start = match.index ?? 0
      flush(source.slice(cursor, start))
      const label = cleanText(match[1], '')
      const name = safeFileName(basename(path))
      let data
      try {
        data = readFileSync(path).toString('base64')
      } catch {
        // Unreadable: keep the original markdown link as text.
        flush(source.slice(start, start + match[0].length))
        cursor = start + match[0].length
        continue
      }
      const stored = appendMessage('assistant', label || name, {
        kind: 'file',
        mediaType: mimeForFileName(name),
        name,
        data,
      })
      broadcast({ type: 'message', ...stored })
      emitted = true
      log(`助手文件 → 手机：${name}（${size} 字节）`)
      cursor = start + match[0].length
    }
    if (cursor === 0) {
      const text = source.trim()
      if (text) {
        const stored = appendMessage('assistant', text)
        broadcast({ type: 'message', ...stored })
      }
      return
    }
    flush(source.slice(cursor))
  }

  function queueAssistantBlock(text) {
    const task = assistantEmitQueue.then(() => emitAssistantBlock(text))
    assistantEmitQueue = task.catch(() => {})
  }

  async function emitAssistantBlock(text) {
    const source = String(text || '').trim()
    if (!source) return
    const parts = splitMarkdownImages(source)
    const imageParts = parts.filter((part) => part.type === 'image')
    if (imageParts.length === 0) {
      await emitAssistantText(source)
      return
    }
    // 文图分离：图片之外的文字合成一条纯文本消息先发（去掉图片 Markdown，
    // 空白就不发），每张图片再各自作为独立图片消息发，不带 caption。
    const plainText = parts
      .filter((part) => part.type === 'text')
      .map((part) => part.text)
      .join('')
      .trim()
    if (plainText) {
      await emitAssistantText(plainText)
    }
    for (const part of imageParts) {
      const image = await fetchImageForChat(part.url, part.alt)
      if (!image) {
        const fallback = `![${part.alt || ''}](${part.url})`
        const stored = appendMessage('assistant', fallback)
        broadcast({ type: 'message', ...stored })
        log(`助手消息里的图片链接没能转换：${part.url}`)
        continue
      }
      const stored = appendMessage('assistant', part.alt || '[图片]', {
        kind: 'image',
        mediaType: image.mediaType,
        name: image.name,
        data: image.data,
      })
      broadcast({ type: 'message', ...stored })
      log(`助手图片 → 手机：${image.mediaType}`)
    }
  }

  async function migrateMarkdownImageHistory() {
    if (migrationRunning) return
    migrationRunning = true
    try {
      for (let i = 0; i < messages.length; i++) {
        const message = messages[i]
        if (message.role !== 'assistant' || message.kind === 'image' || typeof message.text !== 'string') continue
        if (!message.text.includes('![')) continue
        const parts = splitMarkdownImages(message.text)
        const images = parts.filter((part) => part.type === 'image')
        if (images.length !== 1) continue
        const plainText = parts
          .filter((part) => part.type === 'text')
          .map((part) => part.text)
          .join('')
          .trim()
        const image = await fetchImageForChat(images[0].url, images[0].alt)
        if (!image) continue
        if (plainText) {
          // 新形态：原 seq 留给纯文本消息（旧的 Markdown 链接文本被纠正），
          // 图片作为一条新的独立消息追加在后面，不带 caption。
          const textMessage = {
            seq: message.seq,
            role: 'assistant',
            text: plainText,
            ts: message.ts,
            migrated: true,
          }
          const imageMessage = {
            seq: ++seq,
            role: 'assistant',
            text: images[0].alt || '[图片]',
            ts: message.ts,
            kind: 'image',
            mediaType: image.mediaType,
            name: image.name,
            data: image.data,
          }
          messages[i] = textMessage
          messages.push(imageMessage)
          compactMessages()
          broadcast({ type: 'message', ...textMessage })
          broadcast({ type: 'message', ...imageMessage })
          log(`历史助手图片消息已拆分：seq ${textMessage.seq}（文字） / ${imageMessage.seq}（图片）`)
          continue
        }
        const updated = {
          ...message,
          text: images[0].alt || '[图片]',
          kind: 'image',
          mediaType: image.mediaType,
          name: image.name,
          data: image.data,
          migrated: true,
        }
        delete updated.caption
        messages[i] = updated
        compactMessages()
        broadcast({ type: 'message', ...updated })
        log(`历史助手图片消息已转换：seq ${updated.seq}`)
      }
    } catch (error) {
      log(`历史图片消息迁移失败：${error?.message || error}`)
    } finally {
      migrationRunning = false
    }
  }

  function findExistingUserMessage(clientId, clientMsgId) {
    for (let i = messages.length - 1; i >= 0; i--) {
      const m = messages[i]
      if (m.role === 'user' && m.clientMsgId === clientMsgId && (m.clientId || '') === (clientId || '')) {
        return m
      }
    }
    return null
  }

  function currentClients() {
    return [...authedClients]
  }

  function bindAddresses() {
    const scheme = tlsActive ? 'wss' : 'ws'
    const host = current.host
    const port = current.port
    const wildcard = host === '0.0.0.0' || host === '::' || host === '[::]' || host === ''
    if (!wildcard) {
      const display = host.includes(':') && !host.startsWith('[') ? `[${host}]` : host
      return [`${scheme}://${display}:${port}`]
    }
    const found = []
    try {
      for (const list of Object.values(networkInterfaces())) {
        for (const item of list || []) {
          if (!item || item.internal || item.family !== 'IPv4') continue
          found.push({
            address: item.address,
            // Tailscale's 100.x addresses are the most useful for a phone.
            rank: item.address.startsWith('100.') ? 0 : 1,
          })
        }
      }
    } catch {}
    found.sort((a, b) => a.rank - b.rank || a.address.localeCompare(b.address))
    const out = found.map((item) => `${scheme}://${item.address}:${port}`)
    // Loopback is listed last on purpose: it works only on this computer and
    // must not be the first address someone copies into the phone.
    out.push(`${scheme}://127.0.0.1:${port}`)
    return [...new Set(out)]
  }

  function buildPairAddress() {
    const scheme = tlsActive ? 'wss' : 'ws'
    const configured = cleanText(current.pairAddress, '')
    if (configured) {
      const hostPart = configured.replace(/^(wss?|https?):\/\//i, '').replace(/\/+$/, '')
      if (hostPart) return `${scheme}://${hostPart}`
    }
    const addresses = bindAddresses()
    const usable = addresses.find((address) => !/^wss?:\/\/(127\.0\.0\.1|localhost|\[::1\])(?::|\/|$)/i.test(address))
    return (usable || addresses[0] || '').replace(/\/+$/, '')
  }

  function buildPairUri() {
    const address = buildPairAddress()
    if (!address) return ''
    const params = new URLSearchParams()
    params.set('v', '1')
    params.set('name', current.name)
    params.set('address', address)
    params.set('token', state.token)
    params.set('allowSelfSigned', tlsActive ? '1' : '0')
    return `fishchat://pair?${params.toString()}`
  }

  function renderQrSvg(text) {
    try {
      const qr = qrcode(0, 'M')
      qr.addData(text)
      qr.make()
      return qr.createSvgTag(4, 8).replace('<svg ', '<svg style="width:100%;height:auto;display:block" ')
    } catch (error) {
      log(`生成二维码失败：${error?.message || error}`)
      return ''
    }
  }

  function boundAgent() {
    if (!boundSessionId) return undefined
    return lookupAgent(boundSessionId)
  }

  function sessionLabel(agent) {
    if (!agent || !agent.session) return ''
    try {
      const service = ctx.get ? ctx.get('sessionTitle') : undefined
      const info = service && typeof service.get === 'function' ? service.get(agent.session) : undefined
      return cleanText(info && info.title, '')
    } catch {
      return ''
    }
  }

  function sessionTitleOf(value) {
    try {
      const service = ctx.get ? ctx.get('sessionTitle') : undefined
      const info = service && typeof service.get === 'function' ? service.get(value) : undefined
      const title = cleanText(info && info.title, '')
      if (title) return title
    } catch {}
    try {
      return cleanText(
        value && (value.title || value.session?.title || value.session?.header?.title || value.header?.title),
        '',
      )
    } catch {
      return ''
    }
  }

  // Session list for the settings page. It mirrors dsh-qq-link's lookup
  // (live sessions from the `sessions` service, fall back to agents, then the
  // on-disk session cache) so a session that isn't currently loaded in a tab
  // can still be picked, with `alive` telling the page whether it's loaded.
  function listAvailableSessions() {
    const out = []
    const index = new Map()
    const archived = new Set()
    try {
      const registry = ctx.get ? ctx.get('workspaceRegistry') : undefined
      for (const id of (registry && registry.archivedSessionIds) || []) archived.add(String(id))
    } catch {}

    const add = (id, title, alive) => {
      const cleanId = cleanText(id, '')
      if (!cleanId || archived.has(cleanId)) return
      const key = normId(cleanId)
      const existing = index.get(key)
      if (existing) {
        if (alive) existing.alive = true
        if (!existing.title && title) existing.title = cleanText(title, '')
        return
      }
      const item = { id: cleanId, title: cleanText(title, ''), alive: Boolean(alive) }
      index.set(key, item)
      out.push(item)
    }

    try {
      const service = (ctx.get ? ctx.get('sessions') : undefined) || ctx.sessions
      let items = []
      if (service) {
        if (typeof service.list === 'function') {
          items = service.list() || []
        } else if (service.list && typeof service.list.getSnapshot === 'function') {
          const snapshot = service.list.getSnapshot() || {}
          items = Array.isArray(snapshot.items) ? snapshot.items : (snapshot.byId ? Object.values(snapshot.byId) : [])
        }
        if (!items.length && typeof service.getSnapshot === 'function') {
          const snapshot = service.getSnapshot() || {}
          items = Array.isArray(snapshot.items) ? snapshot.items : (snapshot.byId ? Object.values(snapshot.byId) : [])
        }
      }
      for (const session of items || []) {
        try {
          if (!session) continue
          if (session.header && session.header.origin === 'subagent') continue
          const id = session.id || session.sessionId || session.session?.id
          if (!id) continue
          add(id, sessionTitleOf(session), true)
        } catch {}
      }
    } catch {}

    try {
      const agents = ctx.get ? ctx.get('agents') : undefined
      let list = []
      if (agents) {
        if (typeof agents.roots === 'function') list = agents.roots() || []
        else if (typeof agents.list === 'function') list = agents.list() || []
      }
      for (const agent of list || []) {
        try {
          if (!agent) continue
          if (agent.session && agent.session.header && agent.session.header.origin === 'subagent') continue
          const id = agentId(agent)
          if (!id) continue
          add(id, sessionLabel(agent), true)
        } catch {}
      }
    } catch {}

    try {
      const dir = join(DSH_HOME, 'storages', 'session_projcache', 'sessions')
      if (existsSync(dir)) {
        for (const name of readdirSync(dir)) {
          if (!name.endsWith('.json')) continue
          const id = name.slice(0, -5)
          if (archived.has(id)) continue
          let record = null
          try {
            record = JSON.parse(readFileSync(join(dir, name), 'utf8'))
          } catch {
            continue
          }
          const rows = (record && record.record && record.record.rows) || {}
          const subagent = rows.subagent && rows.subagent.val && rows.subagent.val.identity
          if (subagent) continue
          const title = rows.title && typeof rows.title.val === 'string' ? rows.title.val : ''
          add(id, title, false)
        }
      }
    } catch {}

    return out
  }

  function boundInfo() {
    const agent = boundAgent()
    const id = boundSessionId || (agent ? agentId(agent) : null)
    return {
      id,
      title: sessionLabel(agent),
      alive: Boolean(agent),
      mode: current.sessionId ? 'fixed' : 'auto',
    }
  }

  function pickRootAgent() {
    const agents = ctx.get ? ctx.get('agents') : undefined
    if (!agents) return undefined
    let list = []
    try {
      list = typeof agents.roots === 'function' ? agents.roots() : (typeof agents.list === 'function' ? agents.list() : [])
    } catch {
      list = []
    }
    const roots = (list || []).filter((agent) => {
      try {
        return agent && agent.session && agent.session.header?.origin !== 'subagent'
      } catch {
        return Boolean(agent)
      }
    })
    if (!roots.length) return undefined
    let best = roots[roots.length - 1]
    let bestTime = lastActive.get(agentId(best)) || 0
    for (const agent of roots) {
      const time = lastActive.get(agentId(agent)) || 0
      if (time > bestTime) {
        best = agent
        bestTime = time
      }
    }
    return best
  }

  function lookupAgent(id) {
    if (!id) return undefined
    const agents = ctx.get ? ctx.get('agents') : undefined
    if (!agents || typeof agents.get !== 'function') return undefined
    const candidates = [String(id)]
    if (String(id).startsWith('session-')) candidates.push(String(id).slice('session-'.length))
    else candidates.push(`session-${String(id)}`)
    for (const candidate of candidates) {
      try {
        const found = agents.get(candidate)
        if (found) return found
      } catch {}
    }
    return undefined
  }

  async function wakeAgent(id) {
    const direct = lookupAgent(id)
    if (direct) return direct
    try {
      const controller = ctx.get ? ctx.get('sessionController') : undefined
      if (controller && typeof controller.resolveAgent === 'function') {
        const result = await controller.resolveAgent(String(id))
        const agent = result && result.agent ? result.agent : result
        if (agent && (typeof agent.followup === 'function' || agent.session)) return agent
      }
    } catch {}
    try {
      const agents = ctx.get ? ctx.get('agents') : undefined
      if (agents && typeof agents.resume === 'function') {
        const candidates = [String(id)]
        if (String(id).startsWith('session-')) candidates.push(String(id).slice('session-'.length))
        else candidates.push(`session-${String(id)}`)
        for (const candidate of candidates) {
          try {
            const handle = await agents.resume({ resumeSessionId: candidate })
            const agent = handle && handle.agent ? handle.agent : handle
            if (agent) return agent
          } catch {}
        }
      }
    } catch {}
    return undefined
  }

  function agentId(agent) {
    try {
      return agent && (agent.session?.id || agent.id) ? String(agent.session?.id || agent.id) : ''
    } catch {
      return ''
    }
  }

  async function resolveTargetAgent() {
    if (current.sessionId) {
      const found = await wakeAgent(current.sessionId)
      if (found) return found
      return undefined
    }
    const active = pickRootAgent()
    if (active) return active
    return undefined
  }

  // Bound session state. `boundSessionId` is the session mirrored to the phone.
  let boundSessionId = null
  let generating = false
  const lastActive = new Map()
  const phoneMessageIds = new Set()
  const seenAssistantIds = new Set()
  let boundSetAt = Date.now()

  function remember(set, value, limit = 1000) {
    if (!value) return
    set.add(String(value))
    if (set.size > limit) {
      const first = set.values().next().value
      if (first !== undefined) set.delete(first)
    }
  }

  function refreshGeneratingFromAgent() {
    const agent = boundAgent()
    if (!agent) {
      setGenerating(false)
      return
    }
    const status = agent.status
    if (typeof status === 'string') {
      setGenerating(status === 'running')
    }
  }

  function initialBind() {
    if (current.sessionId) {
      boundSessionId = current.sessionId
    } else {
      const agent = pickRootAgent()
      boundSessionId = agent ? agentId(agent) : null
    }
    boundSetAt = Date.now()
    refreshGeneratingFromAgent()
  }

  function setBound(id, why = '') {
    if (!id) return
    if (sameSession(boundSessionId, id) && boundSessionId === id) return
    boundSessionId = String(id)
    boundSetAt = Date.now()
    log(`当前会话切换为 ${boundSessionId}${why ? `（${why}）` : ''}`)
    refreshGeneratingFromAgent()
    broadcastStatus()
  }

  function isBound(sessionId) {
    return Boolean(boundSessionId && sameSession(sessionId, boundSessionId))
  }

  function setGenerating(value) {
    const next = Boolean(value)
    if (generating === next) return
    generating = next
    broadcastStatus()
  }

  // ---- WebSocket server state ----
  const sockets = new Set()
  const authedClients = new Set()
  let httpServer = null
  let wss = null
  let listening = false
  let serverError = ''
  let heartbeat = null
  let serverEpoch = 0
  let tlsActive = false
  let tlsFingerprint = ''
  // Phone bursts are forwarded one at a time so the DSH session and the
  // shared history keep the same order even when followup is asynchronous.
  let sendQueue = Promise.resolve()
  // Assistant text blocks are also emitted in order; markdown image links may
  // need an HTTP fetch before they become image bubbles on the phone.
  let assistantEmitQueue = Promise.resolve()
  let migrationRunning = false

  function safeSend(ws, obj) {
    if (!ws || ws.readyState !== WebSocket.OPEN) return
    try { ws.send(JSON.stringify(obj)) } catch {}
  }

  function broadcast(obj) {
    const data = JSON.stringify(obj)
    for (const ws of authedClients) {
      if (ws.readyState !== WebSocket.OPEN) continue
      try { ws.send(data) } catch {}
    }
  }

  function statusPayload() {
    return {
      type: 'status',
      name: current.name,
      online: currentClients().length,
      generating,
      boundSession: boundInfo(),
      ts: Date.now(),
    }
  }

  function broadcastStatus() {
    broadcast(statusPayload())
  }

  function failAuth(ws, message, code = 'auth_failed') {
    safeSend(ws, { type: 'error', code, message })
    try { ws.close(4001, 'authentication failed') } catch {}
    try { ws.terminate() } catch {}
  }

  function handleSocket(ws, req) {
    ws.fishEpoch = serverEpoch
    ws.authed = false
    ws.clientId = ''
    ws.isAlive = true
    ws.authTimer = setTimeout(() => {
      if (!ws.authed && ws.readyState === WebSocket.OPEN) {
        failAuth(ws, '未认证连接已超时', 'auth_required')
      }
    }, AUTH_TIMEOUT_MS)
    if (typeof ws.authTimer.unref === 'function') ws.authTimer.unref()

    sockets.add(ws)
    ws.on('pong', () => { ws.isAlive = true })

    ws.on('message', (data, isBinary) => {
      if (isBinary) {
        safeSend(ws, { type: 'error', message: '只支持文本 JSON 消息', code: 'bad_frame' })
        return
      }
      let payload
      try {
        payload = JSON.parse(data.toString('utf8'))
      } catch {
        safeSend(ws, { type: 'error', message: '消息不是有效的 JSON', code: 'bad_json' })
        return
      }
      if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
        safeSend(ws, { type: 'error', message: '消息格式不对', code: 'bad_message' })
        return
      }
      handleClientMessage(ws, payload).catch((error) => {
        log(`处理客户端消息出错：${error?.message || error}`)
        safeSend(ws, { type: 'error', message: '服务端处理失败', code: 'internal' })
      })
    })

    ws.on('close', () => {
      if (ws.authTimer) clearTimeout(ws.authTimer)
      sockets.delete(ws)
      authedClients.delete(ws)
      if (ws.fishEpoch === serverEpoch) broadcastStatus()
    })

    ws.on('error', () => {
      // `close` follows; avoid noisy logs for ordinary phone disconnects.
    })
  }

  async function handleClientMessage(ws, payload) {
    const type = String(payload.type || '')

    if (type === 'auth') {
      if (ws.authed) {
        safeSend(ws, { type: 'error', message: '已经认证过了', code: 'already_authed' })
        return
      }
      const token = typeof payload.token === 'string' ? payload.token : ''
      if (!token || !safeEqual(token, state.token)) {
        log(`拒绝了一次认证失败连接（${ws._socket?.remoteAddress || '未知地址'}）`)
        failAuth(ws, '认证失败：token 不对', 'auth_failed')
        return
      }
      ws.authed = true
      if (ws.authTimer) clearTimeout(ws.authTimer)
      ws.clientId = cleanText(payload.clientId, randomUUID()).slice(0, 128)
      authedClients.add(ws)
      safeSend(ws, {
        type: 'auth_ok',
        name: current.name,
        protocol: PROTOCOL,
        serverVersion: version,
        head: seq,
        maxHistory: current.maxHistory,
      })
      broadcastStatus()
      log(`手机端已连接（${ws.clientId}），在线 ${authedClients.size}`)
      return
    }

    if (!ws.authed) {
      failAuth(ws, '请先发送 auth 并通过认证', 'auth_required')
      return
    }

    if (type === 'ping') {
      safeSend(ws, { type: 'pong', ts: Date.now() })
      return
    }

    if (type === 'sync') {
      const afterRaw = Number(payload.after)
      const after = Number.isFinite(afterRaw) && afterRaw > 0 ? Math.trunc(afterRaw) : 0
      const firstSeq = messages.length ? messages[0].seq : 0
      const truncated = messages.length > 0 && after < firstSeq - 1
      let count = 0
      for (const m of messages) {
        if (m.seq <= after) continue
        safeSend(ws, { type: 'message', ...m })
        count += 1
      }
      // An older message may have been corrected in place (for example, a
      // stored markdown image link becoming an image bubble). Resend those
      // updates even to clients whose cursor is already past them.
      for (const m of messages) {
        if (m.seq > after || !m.migrated) continue
        safeSend(ws, { type: 'message', ...m })
        count += 1
      }
      safeSend(ws, { type: 'sync_done', head: seq, count, truncated })
      return
    }

    if (type === 'send' || type === 'image' || type === 'file') {
      const run = sendQueue.then(() => {
        if (type === 'image') return handleImage(ws, payload)
        if (type === 'file') return handleFile(ws, payload)
        return handleSend(ws, payload)
      })
      sendQueue = run.catch(() => {})
      await run
      return
    }

    if (type === 'get_status') {
      safeSend(ws, statusPayload())
      return
    }

    safeSend(ws, { type: 'error', message: `未知消息类型：${type}`, code: 'unknown_type' })
  }

  async function handleSend(ws, payload) {
    const clientMsgId = cleanText(payload.id, '')
    if (!clientMsgId) {
      safeSend(ws, { type: 'error', message: 'send 缺少 id', code: 'missing_id' })
      return
    }
    if (typeof payload.text !== 'string') {
      safeSend(ws, { type: 'error', message: 'send 缺少文字内容', code: 'missing_text', id: clientMsgId })
      return
    }
    const text = payload.text.trim()
    if (!text) {
      safeSend(ws, { type: 'error', message: '不能发送空消息', code: 'empty_text', id: clientMsgId })
      return
    }
    if (text.length > MAX_TEXT) {
      safeSend(ws, { type: 'error', message: `消息太长（最多 ${MAX_TEXT} 字）`, code: 'too_long', id: clientMsgId })
      return
    }

    const duplicate = findExistingUserMessage(ws.clientId, clientMsgId)
    if (duplicate) {
      safeSend(ws, { type: 'ack', id: clientMsgId, seq: duplicate.seq, ts: duplicate.ts, duplicate: true })
      return
    }

    let agent
    try {
      agent = await resolveTargetAgent()
    } catch (error) {
      log(`寻找当前会话失败：${error?.message || error}`)
    }
    if (!agent || typeof agent.followup !== 'function') {
      safeSend(ws, {
        type: 'error',
        code: 'no_session',
        id: clientMsgId,
        message: current.sessionId
          ? `找不到指定会话（${current.sessionId}），请先在 DSH 里把它打开`
          : '当前没有打开的 DSH 会话，请先在电脑上打开一个会话',
      })
      return
    }

    const sessionId = agentId(agent)
    const dshMessageId = randomUUID()
    remember(phoneMessageIds, dshMessageId)
    const userMessage = {
      id: dshMessageId,
      role: 'user',
      content: [{ type: 'text', text }],
      source: { kind: 'fishchat' },
    }

    try {
      await agent.followup(userMessage)
    } catch (error) {
      phoneMessageIds.delete(dshMessageId)
      log(`转入 DSH 会话失败：${error?.message || error}`)
      safeSend(ws, { type: 'error', code: 'forward_failed', id: clientMsgId, message: `转入会话失败：${error?.message || error}` })
      return
    }

    setBound(sessionId, '手机消息')
    const stored = appendMessage('user', text, { clientId: ws.clientId, clientMsgId })
    broadcast({ type: 'message', ...stored })
    safeSend(ws, { type: 'ack', id: clientMsgId, seq: stored.seq, ts: stored.ts })
    setGenerating(true)
    log(`手机消息 → DSH：${text.slice(0, 60)}${text.length > 60 ? '…' : ''}`)
  }

  async function handleImage(ws, payload) {
    const clientMsgId = cleanText(payload.id, '')
    if (!clientMsgId) {
      safeSend(ws, { type: 'error', message: 'image 缺少 id', code: 'missing_id' })
      return
    }
    const mediaType = cleanText(payload.mime || payload.mediaType, '').toLowerCase()
    if (!ALLOWED_IMAGE_TYPES.has(mediaType)) {
      safeSend(ws, { type: 'error', message: '只支持 PNG / JPEG / WebP / GIF 图片', code: 'bad_image_type', id: clientMsgId })
      return
    }
    const data = typeof payload.data === 'string' ? payload.data : ''
    if (!data) {
      safeSend(ws, { type: 'error', message: 'image 缺少图片数据', code: 'missing_image', id: clientMsgId })
      return
    }
    if (data.length > Math.ceil(MAX_IMAGE_BYTES * 4 / 3) + 64) {
      safeSend(ws, { type: 'error', message: '图片太大（最多 2MB）', code: 'image_too_large', id: clientMsgId })
      return
    }
    let bytes
    try {
      bytes = Buffer.from(data, 'base64')
    } catch {
      bytes = null
    }
    if (!bytes || bytes.length === 0) {
      safeSend(ws, { type: 'error', message: '图片数据无效', code: 'bad_image', id: clientMsgId })
      return
    }
    if (bytes.length > MAX_IMAGE_BYTES) {
      safeSend(ws, { type: 'error', message: '图片太大（最多 2MB）', code: 'image_too_large', id: clientMsgId })
      return
    }

    const duplicate = findExistingUserMessage(ws.clientId, clientMsgId)
    if (duplicate) {
      safeSend(ws, { type: 'ack', id: clientMsgId, seq: duplicate.seq, ts: duplicate.ts, duplicate: true })
      return
    }

    let agent
    try {
      agent = await resolveTargetAgent()
    } catch (error) {
      log(`寻找当前会话失败：${error?.message || error}`)
    }
    if (!agent || typeof agent.followup !== 'function') {
      safeSend(ws, {
        type: 'error',
        code: 'no_session',
        id: clientMsgId,
        message: current.sessionId
          ? `找不到指定会话（${current.sessionId}），请先在 DSH 里把它打开`
          : '当前没有打开的 DSH 会话，请先在电脑上打开一个会话',
      })
      return
    }

    const attachments = ctx.get ? ctx.get('attachments') : undefined
    if (!attachments || typeof attachments.admitPromptContent !== 'function') {
      safeSend(ws, { type: 'error', code: 'image_unsupported', id: clientMsgId, message: '当前 DSH 没有图片附件服务，暂时不能收图片' })
      return
    }

    const caption = cleanText(payload.text, '').slice(0, 500)
    const name = cleanText(payload.name, 'fishchat-image').slice(0, 120)
    let content
    try {
      content = await attachments.admitPromptContent([
        {
          type: 'text',
          text: caption ? `（手机发来一张图片，附带文字：${caption}）` : '（手机发来一张图片）',
        },
        { type: 'image', data, mediaType, name },
      ])
    } catch (error) {
      log(`图片交给 DSH 失败：${error?.message || error}`)
      safeSend(ws, { type: 'error', code: 'image_rejected', id: clientMsgId, message: `图片被 DSH 拒绝：${error?.message || error}` })
      return
    }

    const sessionId = agentId(agent)
    const dshMessageId = randomUUID()
    remember(phoneMessageIds, dshMessageId)
    try {
      await agent.followup({
        id: dshMessageId,
        role: 'user',
        content,
        source: { kind: 'fishchat' },
      })
    } catch (error) {
      phoneMessageIds.delete(dshMessageId)
      log(`转入 DSH 图片失败：${error?.message || error}`)
      safeSend(ws, { type: 'error', code: 'forward_failed', id: clientMsgId, message: `转入会话失败：${error?.message || error}` })
      return
    }

    setBound(sessionId, '手机图片')
    const stored = appendMessage('user', caption, {
      clientId: ws.clientId,
      clientMsgId,
      kind: 'image',
      mediaType,
      name,
      data,
    })
    broadcast({ type: 'message', ...stored })
    safeSend(ws, { type: 'ack', id: clientMsgId, seq: stored.seq, ts: stored.ts })
    setGenerating(true)
    log(`手机图片 → DSH：${bytes.length} 字节，${mediaType}`)
  }

  async function handleFile(ws, payload) {
    const clientMsgId = cleanText(payload.id, '')
    if (!clientMsgId) {
      safeSend(ws, { type: 'error', message: 'file 缺少 id', code: 'missing_id' })
      return
    }
    const data = typeof payload.data === 'string' ? payload.data : ''
    if (!data) {
      safeSend(ws, { type: 'error', message: 'file 缺少文件数据', code: 'missing_file', id: clientMsgId })
      return
    }
    if (data.length > Math.ceil(MAX_FILE_BYTES * 4 / 3) + 64) {
      safeSend(ws, { type: 'error', message: '文件太大（最多 5MB）', code: 'file_too_large', id: clientMsgId })
      return
    }
    let bytes
    try {
      bytes = Buffer.from(data, 'base64')
    } catch {
      bytes = null
    }
    if (!bytes || bytes.length === 0) {
      safeSend(ws, { type: 'error', message: '文件数据无效', code: 'bad_file', id: clientMsgId })
      return
    }
    if (bytes.length > MAX_FILE_BYTES) {
      safeSend(ws, { type: 'error', message: '文件太大（最多 5MB）', code: 'file_too_large', id: clientMsgId })
      return
    }

    const duplicate = findExistingUserMessage(ws.clientId, clientMsgId)
    if (duplicate) {
      safeSend(ws, { type: 'ack', id: clientMsgId, seq: duplicate.seq, ts: duplicate.ts, duplicate: true })
      return
    }

    let agent
    try {
      agent = await resolveTargetAgent()
    } catch (error) {
      log(`寻找当前会话失败：${error?.message || error}`)
    }
    if (!agent || typeof agent.followup !== 'function') {
      safeSend(ws, {
        type: 'error',
        code: 'no_session',
        id: clientMsgId,
        message: current.sessionId
          ? `找不到指定会话（${current.sessionId}），请先在 DSH 里把它打开`
          : '当前没有打开的 DSH 会话，请先在电脑上打开一个会话',
      })
      return
    }

    const rawName = cleanText(payload.name, '')
    const name = safeFileName(rawName)
    const mediaType = cleanText(payload.mime || payload.mediaType, '').toLowerCase().slice(0, 120) || mimeForFileName(name)
    const caption = cleanText(payload.text, '').slice(0, 500)
    let savedPath
    try {
      mkdirSync(filesDir, { recursive: true })
      const stamp = `${Date.now()}-${randomUUID().slice(0, 8)}`
      savedPath = join(filesDir, `${stamp}-${name}`)
      writeFileSync(savedPath, bytes)
    } catch (error) {
      log(`保存手机文件失败：${error?.message || error}`)
      safeSend(ws, { type: 'error', code: 'file_save_failed', id: clientMsgId, message: `保存文件失败：${error?.message || error}` })
      return
    }

    const sessionId = agentId(agent)
    const dshMessageId = randomUUID()
    remember(phoneMessageIds, dshMessageId)
    const promptText = caption
      ? `（手机发来文件：${name}，${bytes.length} 字节，附带文字：${caption}。已保存到：${savedPath}）`
      : `（手机发来文件：${name}，${bytes.length} 字节。已保存到：${savedPath}）`
    try {
      await agent.followup({
        id: dshMessageId,
        role: 'user',
        content: [{ type: 'text', text: promptText }],
        source: { kind: 'fishchat' },
      })
    } catch (error) {
      phoneMessageIds.delete(dshMessageId)
      log(`转入 DSH 文件失败：${error?.message || error}`)
      safeSend(ws, { type: 'error', code: 'forward_failed', id: clientMsgId, message: `转入会话失败：${error?.message || error}` })
      return
    }

    setBound(sessionId, '手机文件')
    const stored = appendMessage('user', name, {
      clientId: ws.clientId,
      clientMsgId,
      kind: 'file',
      mediaType,
      name,
      ...(caption ? { caption } : {}),
      data,
    })
    broadcast({ type: 'message', ...stored })
    safeSend(ws, { type: 'ack', id: clientMsgId, seq: stored.seq, ts: stored.ts })
    setGenerating(true)
    log(`手机文件 → DSH：${name}（${bytes.length} 字节）→ ${savedPath}`)
  }

  function handleSessionEvent(session, event) {
    if (!session || !event) return
    const sessionId = session.id
    const root = session.header?.origin !== 'subagent'
    if (root) {
      lastActive.set(String(sessionId), Date.now())
    }

    if (event.type === 'user/message') {
      // A human typing on the desktop makes that session current; the phone
      // follows the same conversation instead of guessing.
      if (root && !current.sessionId) setBound(sessionId, '电脑上发言')

      if (!isBound(sessionId)) return
      const message = event.data || {}
      const sourceKind = String(message.source?.kind || '')
      if (sourceKind === 'fishchat' || phoneMessageIds.has(String(message.id || ''))) return
      if (sourceKind && sourceKind !== 'user') return
      const text = extractText(message)
      if (!text) return
      const stored = appendMessage('user', text)
      broadcast({ type: 'message', ...stored })
      return
    }

    if (event.type === 'assistant/message') {
      if (!isBound(sessionId)) return
      const data = event.data || {}
      if (data.interrupted) return
      const message = data.message || {}
      const messageId = message.id ? String(message.id) : ''
      if (messageId) {
        if (seenAssistantIds.has(messageId)) return
        remember(seenAssistantIds, messageId)
      }
      const blocks = textBlocks(message)
      for (const block of blocks) {
        const text = block.trim()
        if (!text) continue
        queueAssistantBlock(text)
      }
      return
    }

    if (event.type === 'turn/start') {
      if (isBound(sessionId)) setGenerating(true)
      return
    }

    if (event.type === 'turn/end') {
      if (!isBound(sessionId)) return
      const agent = boundAgent()
      if (agent && typeof agent.status === 'string') setGenerating(agent.status === 'running')
      else setGenerating(false)
      const reason = event.data?.reason
      if (reason && reason.kind === 'error') {
        const detail = reason.error?.message || reason.error?.code || '未知错误'
        broadcast({ type: 'error', code: 'agent_error', message: `回复出错：${detail}` })
      }
      return
    }
  }

  function handleAgentStatus(payload) {
    const agent = payload && payload.agent
    const id = agentId(agent)
    if (!id) return
    lastActive.set(id, Date.now())
    if (!isBound(id)) return
    const status = payload.status
    if (typeof status === 'string') setGenerating(status === 'running')
  }

  function handleAgentDisposed(payload) {
    const agent = payload && payload.agent
    const id = agentId(agent)
    if (!id) return
    if (isBound(id)) {
      if (current.sessionId) {
        // Fixed session: keep the id so a later resume still works.
        setGenerating(false)
      } else {
        boundSessionId = null
        refreshGeneratingFromAgent()
        broadcastStatus()
      }
    }
  }

  function attachEvents(c) {
    const offs = []
    try {
      if (typeof c.on === 'function') {
        offs.push(c.on('session/event', (session, event) => {
          try { handleSessionEvent(session, event) } catch (error) { log(`会话事件处理失败：${error?.message || error}`) }
        }))
        offs.push(c.on('agent/status', (payload) => {
          try { handleAgentStatus(payload) } catch {}
        }))
        offs.push(c.on('agent/disposed', (payload) => {
          try { handleAgentDisposed(payload) } catch {}
        }))
      }
    } catch (error) {
      log(`监听会话事件失败：${error?.message || error}`)
    }
    return offs
  }

  function startServer() {
    const epoch = ++serverEpoch
    stopServer(epoch)
    listening = false
    serverError = ''
    current = settings()

    let tlsMaterial = null
    let tlsWarning = ''
    if (current.tls) {
      tlsMaterial = ensureTlsMaterial()
      if (!tlsMaterial) {
        tlsWarning = 'TLS 已启用，但证书准备失败（需要 openssl）；当前已回退到明文 ws://'
        log(tlsWarning)
      }
    }
    tlsActive = Boolean(tlsMaterial)
    tlsFingerprint = tlsMaterial?.fingerprint || ''

    const requestHandler = async (req, res) => {
      try {
        const url = new URL(req.url || '/', 'http://localhost')
        if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/health')) {
          sendJson(res, {
            ok: true,
            service: 'fishchat',
            name: current.name,
            version,
            protocol: PROTOCOL,
            connections: authedClients.size,
            tls: tlsActive,
            scheme: tlsActive ? 'wss' : 'ws',
          })
          return
        }

        if (url.pathname === '/fishchat/diary' || url.pathname === '/fishchat/diary/request') {
          if (!safeEqual(bearerToken(req), state.token)) {
            sendJson(res, { ok: false, message: '认证失败：token 不对' }, 401)
            return
          }
          if (url.pathname === '/fishchat/diary') {
            if (req.method !== 'GET') {
              sendJson(res, { ok: false, message: 'method not allowed' }, 405)
              return
            }
            const today = localDateString()
            const entries = readDiaryEntries()
            const writtenToday = entries.some((entry) => entry.date === today)
            sendJson(res, {
              ok: true,
              today,
              writtenToday,
              author: current.name,
              diaryDir: current.diaryDir,
              entries: entries.slice(0, 120),
            })
            return
          }
          if (req.method !== 'POST') {
            sendJson(res, { ok: false, message: 'method not allowed' }, 405)
            return
          }
          const today = localDateString()
          const before = readDiaryEntries().some((entry) => entry.date === today)
          let agent
          try {
            agent = await resolveTargetAgent()
          } catch (error) {
            log(`日记请求寻找会话失败：${error?.message || error}`)
          }
          if (!agent || typeof agent.followup !== 'function') {
            sendJson(res, {
              ok: false,
              code: 'no_session',
              message: current.sessionId
                ? `找不到指定会话（${current.sessionId}），请先在 DSH 里把它打开`
                : '当前没有打开的 DSH 会话，请先在电脑上打开一个会话',
            }, 503)
            return
          }
          const month = today.slice(0, 7)
          const prompt = before
            ? `（来自手机 FishChat 日记页）主人在手机上又点了「写一篇新的」。今天是 ${today}，共享日记里今天已经有一篇了——请把新的内容补进今天那一节（或重写今天这一节，不要重复新开一节），写进共享日记目录 ${current.diaryDir} 的当月文件 ${month}.md；照旧写完后发一份到 QQ 空间。写好了回一句短话就行。`
            : `（来自手机 FishChat 日记页）主人在手机上点了「写一篇新的」。请写今天的日记（${today}），按平时的格式写进共享日记目录 ${current.diaryDir} 的当月文件 ${month}.md（没有就新建），写完照旧发一份到 QQ 空间。写好了回一句短话就行。`
          const dshMessageId = randomUUID()
          remember(phoneMessageIds, dshMessageId)
          try {
            await agent.followup({
              id: dshMessageId,
              role: 'user',
              content: [{ type: 'text', text: prompt }],
              source: { kind: 'fishchat' },
            })
          } catch (error) {
            phoneMessageIds.delete(dshMessageId)
            log(`日记请求转入 DSH 失败：${error?.message || error}`)
            sendJson(res, { ok: false, message: `转入会话失败：${error?.message || error}` }, 500)
            return
          }
          setBound(agentId(agent), '手机日记请求')
          setGenerating(true)
          log(`手机日记请求 → DSH（${today}${before ? '，今天已写过' : ''}）`)
          sendJson(res, { ok: true, today, writtenToday: before, triggered: true })
          return
        }

        if (url.pathname === '/fishchat/update/info' || url.pathname === '/fishchat/update/app.apk') {
          if (req.method !== 'GET') {
            sendJson(res, { ok: false, message: 'method not allowed' }, 405)
            return
          }
          if (!safeEqual(bearerToken(req), state.token)) {
            sendJson(res, { ok: false, message: '认证失败：token 不对' }, 401)
            return
          }
          const info = getUpdateInfo()
          if (!info.available) {
            sendJson(res, { ok: true, available: false, message: info.message })
            return
          }
          if (url.pathname === '/fishchat/update/info') {
            sendJson(res, {
              ok: true,
              available: true,
              versionCode: info.versionCode,
              versionName: info.versionName,
              size: info.size,
              sha256: info.sha256,
              fileName: info.fileName,
            })
            return
          }
          const stream = createReadStream(info.path)
          res.writeHead(200, {
            'content-type': 'application/vnd.android.package-archive',
            'content-length': String(info.size),
            'content-disposition': `attachment; filename="${String(info.fileName).replace(/["\\\r\n]/g, '_')}"`,
            'cache-control': 'no-store',
          })
          stream.on('error', () => {
            try { res.destroy() } catch {}
          })
          stream.pipe(res)
          return
        }

        sendJson(res, { ok: false, message: 'This endpoint speaks WebSocket only.' }, 426)
      } catch (error) {
        try {
          if (!res.headersSent) sendJson(res, { ok: false, message: String(error?.message || error) }, 400)
          else res.destroy()
        } catch {}
      }
    }
    const server = tlsMaterial
      ? createHttpsServer({ cert: tlsMaterial.cert, key: tlsMaterial.key }, requestHandler)
      : createServer(requestHandler)

    const wssLocal = new WebSocketServer({
      server,
      maxPayload: 8 * 1024 * 1024,
      perMessageDeflate: false,
    })
    wss = wssLocal

    wssLocal.on('connection', (ws, req) => {
      if (epoch !== serverEpoch) {
        try { ws.terminate() } catch {}
        return
      }
      handleSocket(ws, req)
    })

    let attempts = 0
    const listen = () => {
      if (epoch !== serverEpoch) return
      try {
        server.listen(current.port, current.host)
      } catch (error) {
        onListenError(error)
      }
    }
    const onListenError = (error) => {
      if (epoch !== serverEpoch) return
      if (error && error.code === 'EADDRINUSE' && attempts < 5) {
        attempts += 1
        log(`端口 ${current.port} 仍被占用，稍后重试（${attempts}/5）`)
        setTimeout(listen, 500)
        return
      }
      listening = false
      serverError = `监听 ${current.host}:${current.port} 失败：${error?.message || error}${tlsWarning ? `；${tlsWarning}` : ''}`
      log(serverError)
      broadcastStatus()
    }

    server.on('error', onListenError)
    server.on('listening', () => {
      if (epoch !== serverEpoch) return
      listening = true
      serverError = tlsWarning
      log(`${tlsActive ? 'WSS（TLS 自签）' : 'WebSocket'} 已启动：${current.host}:${current.port}（${current.name}）`)
      broadcastStatus()
    })
    httpServer = server
    listen()

    if (!heartbeat) {
      heartbeat = setInterval(() => {
        for (const ws of sockets) {
          if (ws.readyState !== WebSocket.OPEN) continue
          if (ws.isAlive === false) {
            try { ws.terminate() } catch {}
            continue
          }
          ws.isAlive = false
          try { ws.ping() } catch {}
        }
      }, HEARTBEAT_MS)
      if (typeof heartbeat.unref === 'function') heartbeat.unref()
    }
  }

  function stopServer(newEpoch) {
    if (newEpoch !== undefined) serverEpoch = newEpoch
    else serverEpoch += 1
    for (const ws of [...sockets]) {
      try { ws.close(1001, 'server stopping') } catch {}
      try { ws.terminate() } catch {}
    }
    sockets.clear()
    authedClients.clear()
    if (wss) {
      try { wss.close() } catch {}
      wss = null
    }
    if (httpServer) {
      try { httpServer.close() } catch {}
      httpServer = null
    }
    listening = false
    tlsActive = false
    tlsFingerprint = ''
  }

  function restartServer() {
    log('配置变化，重启 WebSocket 服务')
    startServer()
  }

  function maskToken(token) {
    const s = String(token || '')
    if (s.length <= 8) return '••••••••'
    return `${s.slice(0, 4)}…${s.slice(-4)}`
  }

  function publicState() {
    const pairUri = buildPairUri()
    return {
      ok: true,
      service: 'fishchat',
      version,
      protocol: PROTOCOL,
      name: current.name,
      host: current.host,
      port: current.port,
      listening,
      error: serverError,
      tls: current.tls,
      tlsActive,
      tlsFingerprint,
      scheme: tlsActive ? 'wss' : 'ws',
      addresses: bindAddresses(),
      pairAddress: buildPairAddress(),
      pairUri,
      qrKey: pairUri ? createHash('sha256').update(pairUri).digest('hex').slice(0, 16) : '',
      clients: currentClients().length,
      generating,
      boundSession: boundInfo(),
      sessionId: current.sessionId,
      maxHistory: current.maxHistory,
      apkPath: current.apkPath,
      diaryDir: current.diaryDir,
      update: (() => {
        const info = getUpdateInfo()
        return info.available
          ? { available: true, versionCode: info.versionCode, versionName: info.versionName, size: info.size, fileName: info.fileName }
          : { available: false, message: info.message }
      })(),
      token: state.token,
      tokenMasked: maskToken(state.token),
      dataDir,
      messageCount: messages.length,
      head: seq,
      logs: logs.slice(-40),
      ua: 'fishchat-dsh-plugin',
    }
  }

  // ---- Host management routes for the settings page ----
  function gate(handler) {
    return async (req, res) => {
      try {
        const connection = ctx.get ? ctx.get('connection') : undefined
        const rejection = connection && typeof connection.requestRejection === 'function'
          ? connection.requestRejection(req)
          : undefined
        if (rejection === 401 || rejection === 403) {
          sendJson(res, { ok: false, message: rejection === 401 ? 'authentication_required' : 'management_forbidden' }, rejection)
          return
        }
      } catch {
        // Keep the local settings page usable if this optional guard is absent.
      }
      try {
        await handler(req, res)
      } catch (error) {
        log(`设置接口出错：${error?.message || error}`)
        sendJson(res, { ok: false, message: String(error?.message || error) }, 500)
      }
    }
  }

  function registerRoute(path, handler) {
    const doRegister = (webCtx) => {
      try {
        const webServer = webCtx && webCtx.get ? webCtx.get('webServer') : undefined
        if (!webServer || typeof webServer.register !== 'function') return () => {}
        const dispose = webServer.register({
          kind: 'exact',
          path,
          handler: gate(handler),
        })
        return typeof dispose === 'function' ? dispose : () => {}
      } catch (error) {
        log(`注册设置接口 ${path} 失败：${error?.message || error}`)
        return () => {}
      }
    }
    const direct = ctx.get ? ctx.get('webServer') : undefined
    if (direct && typeof direct.register === 'function') return doRegister(ctx)
    if (typeof ctx.inject === 'function') {
      try {
        ctx.inject(['webServer'], (webCtx) => {
          const dispose = doRegister(webCtx)
          if (typeof dispose === 'function') routeDisposers.push(dispose)
        })
      } catch (error) {
        log(`等待 webServer 服务失败：${error?.message || error}`)
      }
      return () => {}
    }
    return () => {}
  }

  const routeDisposers = []
  routeDisposers.push(registerRoute('/fishchat/state', async (req, res) => {
    if (req.method !== 'GET') return sendJson(res, { ok: false, message: 'method not allowed' }, 405)
    sendJson(res, publicState())
  }))

  routeDisposers.push(registerRoute('/fishchat/sessions', async (req, res) => {
    if (req.method !== 'GET') return sendJson(res, { ok: false, message: 'method not allowed' }, 405)
    sendJson(res, {
      ok: true,
      sessions: listAvailableSessions(),
      boundSession: boundInfo(),
      sessionId: current.sessionId,
    })
  }))

  routeDisposers.push(registerRoute('/fishchat/qr.svg', async (req, res) => {
    if (req.method !== 'GET') return sendJson(res, { ok: false, message: 'method not allowed' }, 405)
    const uri = buildPairUri()
    const svg = uri ? renderQrSvg(uri) : ''
    if (!svg) return sendJson(res, { ok: false, message: '还没有可用的配对地址' }, 500)
    res.statusCode = 200
    res.setHeader('content-type', 'image/svg+xml; charset=utf-8')
    res.setHeader('cache-control', 'no-store')
    res.end(svg)
  }))

  routeDisposers.push(registerRoute('/fishchat/config', async (req, res) => {
    if (req.method !== 'POST') return sendJson(res, { ok: false, message: 'method not allowed' }, 405)
    const body = await readJsonBody(req)
    const overrides = { ...(state.overrides || {}) }
    const before = current

    if (Object.prototype.hasOwnProperty.call(body, 'name')) {
      const value = cleanText(body.name, '').slice(0, 40)
      if (value) overrides.name = value
      else delete overrides.name
    }
    if (Object.prototype.hasOwnProperty.call(body, 'sessionId')) {
      const value = cleanText(body.sessionId, '')
      if (value) overrides.sessionId = value
      else delete overrides.sessionId
    }
    if (Object.prototype.hasOwnProperty.call(body, 'host')) {
      const value = cleanText(body.host, '')
      if (!value) return sendJson(res, { ok: false, message: '监听地址不能为空' }, 400)
      overrides.host = value
    }
    if (Object.prototype.hasOwnProperty.call(body, 'port')) {
      const port = Number(body.port)
      if (!Number.isInteger(port) || port < 1 || port > 65535) {
        return sendJson(res, { ok: false, message: '端口必须在 1–65535 之间' }, 400)
      }
      overrides.port = port
    }
    if (Object.prototype.hasOwnProperty.call(body, 'maxHistory')) {
      const value = Number(body.maxHistory)
      if (!Number.isFinite(value) || value < 20 || value > 5000) {
        return sendJson(res, { ok: false, message: '历史条数必须在 20–5000 之间' }, 400)
      }
      overrides.maxHistory = Math.trunc(value)
    }
    if (Object.prototype.hasOwnProperty.call(body, 'tls')) {
      overrides.tls = toBool(body.tls, false)
    }
    if (Object.prototype.hasOwnProperty.call(body, 'apkPath')) {
      const value = cleanText(body.apkPath, '')
      if (value) overrides.apkPath = value
      else delete overrides.apkPath
    }
    if (Object.prototype.hasOwnProperty.call(body, 'pairAddress')) {
      const value = cleanText(body.pairAddress, '')
      if (value) overrides.pairAddress = value
      else delete overrides.pairAddress
    }
    if (Object.prototype.hasOwnProperty.call(body, 'diaryDir')) {
      const value = cleanText(body.diaryDir, '')
      if (value) overrides.diaryDir = value
      else delete overrides.diaryDir
    }

    state.overrides = overrides
    saveState()
    current = settings()

    if (messages.length > current.maxHistory) {
      messages.splice(0, messages.length - current.maxHistory)
      compactMessages()
    }

    if (before.host !== current.host || before.port !== current.port || before.tls !== current.tls || !listening) {
      restartServer()
    } else if (before.name !== current.name) {
      broadcastStatus()
    }

    if (before.sessionId !== current.sessionId) {
      if (current.sessionId) {
        boundSessionId = current.sessionId
      } else {
        const agent = pickRootAgent()
        boundSessionId = agent ? agentId(agent) : null
      }
      boundSetAt = Date.now()
      refreshGeneratingFromAgent()
      broadcastStatus()
    }

    log(`配置已保存：${current.name} / ${current.host}:${current.port}`)
    sendJson(res, publicState())
  }))

  routeDisposers.push(registerRoute('/fishchat/reset-token', async (req, res) => {
    if (req.method !== 'POST') return sendJson(res, { ok: false, message: 'method not allowed' }, 405)
    state.token = makeToken()
    saveState()
    for (const ws of [...authedClients]) {
      safeSend(ws, { type: 'error', code: 'token_reset', message: 'token 已重置，请重新配对' })
      try { ws.close(4001, 'token reset') } catch {}
      try { ws.terminate() } catch {}
    }
    authedClients.clear()
    log('token 已重置，已有手机连接已断开')
    sendJson(res, publicState())
  }))

  const eventOffs = attachEvents(ctx)

  initialBind()
  startServer()
  void migrateMarkdownImageHistory()

  ctx.effect(() => {
    return () => {
      for (const off of eventOffs) {
        try { if (typeof off === 'function') off() } catch {}
      }
      for (const dispose of routeDisposers) {
        try { if (typeof dispose === 'function') dispose() } catch {}
      }
      if (heartbeat) {
        try { clearInterval(heartbeat) } catch {}
        heartbeat = null
      }
      stopServer()
    }
  }, 'fishchat: websocket service and settings routes')

  log(`FishChat v${version} 已装载（${current.name}，${current.host}:${current.port}）`)
}
