window.__ModuleLoader__.load({
  id: '@local/fishchat',
  factory(require) {
    const React = require('react')
    const h = React.createElement
    const { useEffect, useRef, useState } = React

    const STATE_PATH = '/fishchat/state'
    const CONFIG_PATH = '/fishchat/config'
    const RESET_PATH = '/fishchat/reset-token'
    const SESSIONS_PATH = '/fishchat/sessions'

    const CSS = `
.fishchat-panel { display:flex; flex-direction:column; gap:16px; padding:4px 0 32px; color:var(--dsw-alias-label-primary, #1f2328); font-size:14px; line-height:1.55; }
.fishchat-head { display:flex; align-items:center; justify-content:space-between; gap:12px; flex-wrap:wrap; }
.fishchat-title { margin:0; font-size:18px; font-weight:650; }
.fishchat-sub { margin:2px 0 0; color:var(--dsw-alias-label-secondary, #6b7280); font-size:13px; }
.fishchat-pill { display:inline-flex; align-items:center; gap:6px; padding:4px 10px; border-radius:999px; font-size:12px; border:1px solid var(--dsw-alias-border-l2, rgba(128,128,128,.35)); background:var(--dsw-alias-bg-layer-1, transparent); white-space:nowrap; }
.fishchat-dot { width:8px; height:8px; border-radius:50%; background:var(--dsw-alias-state-idle-primary, #9ca3af); }
.fishchat-dot.on { background:var(--dsw-alias-state-success-primary, #22c55e); }
.fishchat-dot.busy { background:var(--dsw-alias-state-warn-primary, #f59e0b); }
.fishchat-card { border:1px solid var(--dsw-alias-border-l1, rgba(128,128,128,.22)); background:var(--dsw-alias-bg-layer-1, rgba(128,128,128,.05)); border-radius:12px; padding:14px 16px; }
.fishchat-card h3 { margin:0 0 10px; font-size:14px; font-weight:600; }
.fishchat-grid { display:grid; grid-template-columns:repeat(auto-fit, minmax(180px, 1fr)); gap:10px 14px; }
.fishchat-kv { display:flex; flex-direction:column; gap:2px; min-width:0; }
.fishchat-k { color:var(--dsw-alias-label-secondary, #6b7280); font-size:12px; }
.fishchat-v { overflow-wrap:anywhere; }
.fishchat-mono { font-family:ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size:12.5px; }
.fishchat-muted { color:var(--dsw-alias-label-secondary, #6b7280); font-size:12.5px; }
.fishchat-warn { color:var(--dsw-alias-state-warn-primary, #b45309); }
.fishchat-err { color:var(--dsw-alias-state-error-primary, #c62828); }
.fishchat-token-row { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.fishchat-token { flex:1 1 260px; min-width:0; padding:7px 10px; border-radius:8px; border:1px solid var(--dsw-alias-border-l2, rgba(128,128,128,.35)); background:var(--dsw-alias-bg-base, transparent); overflow-wrap:anywhere; }
.fishchat-btn { font:inherit; font-size:12.5px; cursor:pointer; padding:6px 12px; border-radius:8px; border:1px solid var(--dsw-alias-border-l2, rgba(128,128,128,.35)); background:transparent; color:inherit; transition:background-color .15s, border-color .15s, opacity .15s; }
.fishchat-btn:hover:not(:disabled) { background:var(--dsw-alias-bg-layer-2, rgba(128,128,128,.1)); }
.fishchat-btn:disabled { opacity:.5; cursor:default; }
.fishchat-btn.primary { border-color:transparent; background:var(--dsw-alias-brand-primary, #4d6bfe); color:#fff; font-weight:500; }
.fishchat-btn.primary:hover:not(:disabled) { filter:brightness(.95); }
.fishchat-btn.danger { color:var(--dsw-alias-state-error-primary, #c62828); border-color:var(--dsw-alias-state-error-primary, rgba(198,40,40,.4)); }
.fishchat-form { display:grid; grid-template-columns:repeat(auto-fit, minmax(220px, 1fr)); gap:10px 14px; }
.fishchat-check-field { display:flex; align-items:center; gap:8px; padding:8px 10px; border-radius:8px; border:1px solid var(--dsw-alias-border-l2, rgba(128,128,128,.35)); background:var(--dsw-alias-bg-base, transparent); cursor:pointer; }
.fishchat-field { display:flex; flex-direction:column; gap:4px; }
.fishchat-field label { font-size:12px; color:var(--dsw-alias-label-secondary, #6b7280); }
.fishchat-input { font:inherit; font-size:13px; box-sizing:border-box; width:100%; padding:7px 10px; border-radius:8px; border:1px solid var(--dsw-alias-border-l2, rgba(128,128,128,.35)); background:var(--dsw-alias-bg-base, transparent); color:inherit; }
.fishchat-input:focus { outline:2px solid var(--dsw-alias-brand-primary, #4d6bfe); outline-offset:1px; }
.fishchat-actions { display:flex; gap:8px; align-items:center; flex-wrap:wrap; margin-top:10px; }
.fishchat-note { margin:8px 0 0; color:var(--dsw-alias-label-secondary, #6b7280); font-size:12px; line-height:1.6; }
.fishchat-addresses { display:flex; flex-direction:column; gap:4px; }
.fishchat-address-row { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.fishchat-logs { max-height:220px; overflow:auto; margin:8px 0 0; padding:10px; border-radius:8px; background:var(--dsw-alias-bg-layer-2, rgba(128,128,128,.08)); font-family:ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size:11.5px; white-space:pre-wrap; overflow-wrap:anywhere; }
.fishchat-qr-wrap { display:flex; flex-direction:column; align-items:center; gap:8px; }
.fishchat-qr { width:220px; max-width:100%; height:auto; padding:10px; border-radius:12px; background:#fff; display:block; }
.fishchat-ok { color:var(--dsw-alias-state-success-primary, #15803d); font-size:12.5px; }
`

    async function fetchJson(url, options) {
      const res = await fetch(url, { cache: 'no-store', ...(options || {}) })
      let data = null
      try { data = await res.json() } catch (error) { data = null }
      if (!res.ok || !data || data.ok === false) {
        throw new Error((data && data.message) || `HTTP ${res.status}`)
      }
      return data
    }

    function FishChatSettings() {
      const [info, setInfo] = useState(null)
      const [loadError, setLoadError] = useState('')
      const [form, setForm] = useState({ name: '', host: '', port: '8765', sessionId: '', maxHistory: '500', tls: false, apkPath: '', pairAddress: '' })
      const [showToken, setShowToken] = useState(false)
      const [busy, setBusy] = useState('')
      const [sessions, setSessions] = useState([])
      const [sessionsError, setSessionsError] = useState('')
      const [sessionsBusy, setSessionsBusy] = useState(false)
      const [notice, setNotice] = useState('')
      const [actionError, setActionError] = useState('')
      const [qrSvg, setQrSvg] = useState('')
      const lastQrKey = useRef('')
      const dirtyRef = useRef(false)

      useEffect(() => {
        let stopped = false
        const load = async () => {
          try {
            const data = await fetchJson(STATE_PATH)
            if (stopped) return
            setInfo(data)
            setLoadError('')
            if (data.qrKey && data.qrKey !== lastQrKey.current) {
              lastQrKey.current = data.qrKey
              setQrSvg('')
              try {
                const qrResponse = await fetch('/fishchat/qr.svg', { cache: 'no-store' })
                if (!stopped && qrResponse.ok) setQrSvg(await qrResponse.text())
              } catch (error) {
                // The next poll retries the same key.
                lastQrKey.current = ''
              }
            } else if (!data.qrKey && lastQrKey.current) {
              lastQrKey.current = ''
              setQrSvg('')
            }
            if (!dirtyRef.current) {
              setForm({
                name: data.name || '',
                host: data.host || '',
                port: String(data.port || 8765),
                sessionId: data.sessionId || '',
                maxHistory: String(data.maxHistory || 500),
                tls: Boolean(data.tls),
                apkPath: data.apkPath || '',
                pairAddress: data.pairAddress || '',
              })
            }
          } catch (error) {
            if (stopped) return
            setLoadError(String(error.message || error))
          }
        }
        load()
        const timer = setInterval(load, 2000)
        return () => { stopped = true; clearInterval(timer) }
      }, [])

      const loadSessions = async () => {
        setSessionsBusy(true)
        setSessionsError('')
        try {
          const data = await fetchJson(SESSIONS_PATH)
          setSessions(Array.isArray(data.sessions) ? data.sessions : [])
        } catch (error) {
          setSessionsError(String(error.message || error))
        } finally {
          setSessionsBusy(false)
        }
      }

      useEffect(() => {
        loadSessions()
      }, [])

      const updateField = (key) => (event) => {
        dirtyRef.current = true
        setForm((old) => ({ ...old, [key]: event.target.value }))
      }

      const updateTls = (event) => {
        dirtyRef.current = true
        setForm((old) => ({ ...old, tls: Boolean(event.target.checked) }))
      }

      const copyText = async (text) => {
        try {
          if (navigator.clipboard && navigator.clipboard.writeText) {
            await navigator.clipboard.writeText(text)
            setNotice('已复制到剪贴板')
          } else {
            setNotice('这个窗口不能自动复制，请手动选中复制')
          }
        } catch (error) {
          setNotice('复制失败，请手动选中复制')
        }
      }

      const save = async () => {
        setActionError('')
        setNotice('')
        const port = Number(form.port)
        if (!Number.isInteger(port) || port < 1 || port > 65535) {
          setActionError('端口必须在 1–65535 之间')
          return
        }
        const maxHistory = Number(form.maxHistory)
        if (!Number.isFinite(maxHistory) || maxHistory < 20 || maxHistory > 5000) {
          setActionError('历史条数必须在 20–5000 之间')
          return
        }
        setBusy('save')
        try {
          const data = await fetchJson(CONFIG_PATH, {
            method: 'POST',
            headers: { 'content-type': 'application/json' },
            body: JSON.stringify({
              name: form.name,
              host: form.host,
              port,
              sessionId: form.sessionId,
              maxHistory,
              tls: Boolean(form.tls),
              apkPath: form.apkPath,
              pairAddress: form.pairAddress,
            }),
          })
          dirtyRef.current = false
          setInfo(data)
          setNotice('配置已保存')
        } catch (error) {
          setActionError(String(error.message || error))
        } finally {
          setBusy('')
        }
      }

      const resetToken = async () => {
        if (typeof window !== 'undefined' && typeof window.confirm === 'function') {
          const ok = window.confirm('重置后手机需要重新填写新 token，已连接的手机也会断开。确定重置吗？')
          if (!ok) return
        }
        setActionError('')
        setNotice('')
        setBusy('reset')
        try {
          const data = await fetchJson(RESET_PATH, { method: 'POST' })
          setInfo(data)
          setShowToken(true)
          setNotice('token 已重置，请把新 token 填进手机 App')
        } catch (error) {
          setActionError(String(error.message || error))
        } finally {
          setBusy('')
        }
      }

      if (!info && !loadError) {
        return h('div', { className: 'fishchat-panel' }, h('style', null, CSS), h('div', { className: 'fishchat-muted' }, '正在读取FishChat状态…'))
      }

      if (!info && loadError) {
        return h('div', { className: 'fishchat-panel' },
          h('style', null, CSS),
          h('h2', { className: 'fishchat-title' }, 'FishChat'),
          h('p', { className: 'fishchat-err' }, `读取状态失败：${loadError}`),
          h('p', { className: 'fishchat-note' }, '如果插件刚刚安装，等一会儿再打开这个设置页。')
        )
      }

      const running = Boolean(info.listening)
      const modeFixed = info.boundSession && info.boundSession.mode === 'fixed'
      const bound = info.boundSession || {}
      const sameId = (a, b) => {
        const norm = (value) => String(value || '').replace(/^session-/, '')
        return norm(a) !== '' && norm(a) === norm(b)
      }
      const sessionOptions = Array.isArray(sessions) ? [...sessions] : []
      if (form.sessionId && !sessionOptions.some((s) => s && sameId(s.id, form.sessionId))) {
        sessionOptions.push({
          id: form.sessionId,
          title: sameId(bound.id, form.sessionId) ? (bound.title || '') : '',
          alive: Boolean(bound.alive && sameId(bound.id, form.sessionId)),
        })
      }
      const sessionLabelText = (s) => {
        const title = s && s.title ? String(s.title) : ''
        const id = s && s.id ? String(s.id) : ''
        const name = title ? `${title}（${id}）` : id
        return s && s.alive === false ? `${name} · 未打开` : name
      }

      return h('div', { className: 'fishchat-panel' },
        h('style', null, CSS),
        h('div', { className: 'fishchat-head' },
          h('div', null,
            h('h2', { className: 'fishchat-title' }, `FishChat · ${info.name}`),
            h('p', { className: 'fishchat-sub' }, '不依赖 QQ 的手机私聊通道。电脑开着 DSH，手机就能找到我。')
          ),
          h('span', { className: 'fishchat-pill' },
            h('span', { className: `fishchat-dot ${running ? (info.generating ? 'busy' : 'on') : ''}` }),
            running ? (info.generating ? '正在回复…' : '运行中') : '未监听'
          )
        ),

        info.error ? h('div', { className: 'fishchat-card fishchat-err' }, info.error) : null,
        loadError ? h('div', { className: 'fishchat-card fishchat-warn' }, `刷新状态失败：${loadError}`) : null,
        actionError ? h('div', { className: 'fishchat-card fishchat-err' }, actionError) : null,
        notice ? h('div', { className: 'fishchat-card fishchat-ok' }, notice) : null,

        h('section', { className: 'fishchat-card' },
          h('h3', null, '连接状态'),
          h('div', { className: 'fishchat-grid' },
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '已连接手机'),
              h('span', { className: 'fishchat-v' }, `${info.clients} 台`)
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '监听'),
              h('span', { className: 'fishchat-v fishchat-mono' }, `${info.host}:${info.port}`)
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '传输加密'),
              h('span', { className: 'fishchat-v' }, info.tlsActive ? 'wss（TLS 自签证书）' : 'ws（明文）')
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '手机配对地址'),
              h('div', { className: 'fishchat-addresses' },
                ...(info.addresses || []).map((address, index) => h('div', { className: 'fishchat-address-row', key: address },
                  h('span', { className: 'fishchat-v fishchat-mono' }, address),
                  h('span', { className: 'fishchat-muted' }, /^wss?:\/\/(127\.0\.0\.1|localhost|\[::1\])(?::|\/|$)/i.test(address) ? '仅本机，不能填到手机' : ''),
                  h('button', { className: 'fishchat-btn', type: 'button', onClick: () => copyText(address) }, '复制')
                ))
              )
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '当前会话'),
              h('span', { className: `fishchat-v ${bound.alive ? '' : 'fishchat-warn'}` },
                bound.title ? `${bound.title}（${bound.id || ''}）` : (bound.id || '还没有打开的会话')
              )
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '跟随方式'),
              h('span', { className: 'fishchat-v' }, modeFixed ? '固定会话' : '自动跟随最近发言的会话')
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, '历史消息'),
              h('span', { className: 'fishchat-v' }, `${info.messageCount} 条（最多 ${info.maxHistory} 条）`)
            ),
            h('div', { className: 'fishchat-kv' },
              h('span', { className: 'fishchat-k' }, 'App 更新包'),
              h('span', { className: 'fishchat-v' }, info.update && info.update.available
                ? `v${info.update.versionName || info.update.versionCode}（versionCode ${info.update.versionCode}）`
                : (info.update && info.update.message) || '未配置'
              )
            )
          ),
          h('p', { className: 'fishchat-note' },
            info.host === '127.0.0.1'
              ? '现在只监听本机：用 Tailscale 直连时把监听地址改成 0.0.0.0；用 frp 时保持 127.0.0.1，把 8765 映射出去。'
              : '手机需要能访问上面的地址。Tailscale 网内用 100.x 地址；公网用 frp 映射时请让 frp 指向本机 8765。'
          ),
          info.tlsActive
            ? h('p', { className: 'fishchat-note' }, '当前是自签 TLS（wss://）：手机联系人里要勾选「允许自签证书」，地址写 wss://...。樱花的 TCP 隧道直接用这个地址即可，不需要再开自动 HTTPS。')
            : null
        ),

        h('section', { className: 'fishchat-card' },
          h('h3', null, '扫码连接'),
          info.qrKey
            ? h('div', { className: 'fishchat-qr-wrap' },
                qrSvg
                  ? h('div', {
                      className: 'fishchat-qr',
                      role: 'img',
                      'aria-label': 'FishChat扫码连接二维码',
                      dangerouslySetInnerHTML: { __html: qrSvg },
                    })
                  : h('p', { className: 'fishchat-muted' }, '正在生成二维码…'),
                h('span', { className: 'fishchat-muted' }, `手机 App 联系人页点「扫码」即可直接连接 ${info.name}`)
              )
            : h('p', { className: 'fishchat-muted' }, '还没有可用的配对地址'),
          info.pairAddress
            ? h('p', { className: 'fishchat-note fishchat-mono' }, `二维码地址：${info.pairAddress}`)
            : null,
          h('p', { className: 'fishchat-note' }, '二维码里包含地址和 token，不要发给别人。用樱花时把上面的扫码连接地址填成节点域名:端口；用 Tailscale/局域网可以留空自动取本机地址。')
        ),

        h('section', { className: 'fishchat-card' },
          h('h3', null, '配对 token'),
          h('div', { className: 'fishchat-token-row' },
            h('div', { className: 'fishchat-token fishchat-mono' }, showToken ? info.token : info.tokenMasked),
            h('button', { className: 'fishchat-btn', type: 'button', onClick: () => setShowToken((v) => !v) }, showToken ? '隐藏' : '显示'),
            h('button', { className: 'fishchat-btn', type: 'button', onClick: () => copyText(info.token) }, '复制'),
            h('button', { className: 'fishchat-btn danger', type: 'button', disabled: busy === 'reset', onClick: resetToken }, busy === 'reset' ? '重置中…' : '重置 token')
          ),
          h('p', { className: 'fishchat-note' }, '手机首次连接时填「地址 + token」。token 只保存在这台电脑上，重置后旧手机需要重新配对。')
        ),

        h('section', { className: 'fishchat-card' },
          h('h3', null, '服务设置'),
          h('div', { className: 'fishchat-form' },
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-name' }, '名字（显示在手机上）'),
              h('input', { id: 'fishchat-name', className: 'fishchat-input', value: form.name, maxLength: 40, onChange: updateField('name'), placeholder: '小肥鱼' })
            ),
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-host' }, '监听地址'),
              h('input', { id: 'fishchat-host', className: 'fishchat-input fishchat-mono', value: form.host, onChange: updateField('host'), placeholder: '127.0.0.1' })
            ),
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-port' }, '端口'),
              h('input', { id: 'fishchat-port', className: 'fishchat-input', value: form.port, inputMode: 'numeric', onChange: updateField('port'), placeholder: '8765' })
            ),
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-session' }, '固定会话（可留空，自动跟随最近会话）'),
              h('div', { className: 'fishchat-token-row' },
                h('select', {
                  id: 'fishchat-session',
                  className: 'fishchat-input fishchat-mono',
                  style: { flex: '1 1 260px', minWidth: 0 },
                  value: form.sessionId,
                  onChange: updateField('sessionId'),
                },
                  h('option', { value: '' }, '留空 = 自动跟随最近发言的会话'),
                  ...sessionOptions.map((s) => h('option', { key: s.id, value: s.id }, sessionLabelText(s)))
                ),
                h('button', {
                  className: 'fishchat-btn',
                  type: 'button',
                  disabled: sessionsBusy,
                  onClick: loadSessions,
                }, sessionsBusy ? '刷新中…' : '刷新会话清单')
              ),
              sessionsError ? h('span', { className: 'fishchat-err' }, `会话清单读取失败：${sessionsError}`) : null,
              h('span', { className: 'fishchat-muted' }, '列表里没有？先在电脑上打开那个会话，再点「刷新会话清单」。')
            ),
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-history' }, '历史条数'),
              h('input', { id: 'fishchat-history', className: 'fishchat-input', value: form.maxHistory, inputMode: 'numeric', onChange: updateField('maxHistory'), placeholder: '500' })
            ),
            h('label', { className: 'fishchat-check-field', htmlFor: 'fishchat-tls' },
              h('input', { id: 'fishchat-tls', type: 'checkbox', checked: Boolean(form.tls), onChange: updateTls }),
              h('span', null, '启用 TLS（wss://，自签证书）')
            ),
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-apk' }, '安卓更新包路径（APK，可留空）'),
              h('input', { id: 'fishchat-apk', className: 'fishchat-input fishchat-mono', value: form.apkPath, onChange: updateField('apkPath'), placeholder: '例如 D:/dshworkplace/.../app-debug.apk' })
            ),
            h('div', { className: 'fishchat-field' },
              h('label', { htmlFor: 'fishchat-pair-address' }, '扫码连接地址（手机能访问的地址，可留空）'),
              h('input', { id: 'fishchat-pair-address', className: 'fishchat-input fishchat-mono', value: form.pairAddress, onChange: updateField('pairAddress'), placeholder: '例如 frp-rib.com:14271 或 100.x:8765' })
            )
          ),
          h('div', { className: 'fishchat-actions' },
            h('button', { className: 'fishchat-btn primary', type: 'button', disabled: busy === 'save', onClick: save }, busy === 'save' ? '保存中…' : '保存'),
            h('span', { className: 'fishchat-muted' }, '改监听地址、端口或 TLS 会自动重启服务')
          ),
          h('p', { className: 'fishchat-note' }, '留空固定会话时，手机会跟着你最近在电脑上发言的那个会话；选了固定会话就只和那个会话聊。'),
          h('p', { className: 'fishchat-note' }, '开启 TLS 会在数据目录生成自签证书；手机 App 必须勾选「允许自签证书」。自签证书不校验证书链，适合自己配对的两端；需要严格校验时请用 Tailscale 或换成受信任的证书。'),
          h('p', { className: 'fishchat-note' }, '更新包路径是给手机 App 里「更新」按钮用的：App 会用当前 token 查询并下载这个 APK。同目录有 output-metadata.json 时会自动读 versionCode/versionName；更新包必须和手机当前安装包同签名，每次发版记得把 versionCode 加一。')
        ),

        h('section', { className: 'fishchat-card' },
          h('h3', null, '运行日志'),
          h('details', null,
            h('summary', { className: 'fishchat-muted', style: { cursor: 'pointer' } }, `最近 ${(info.logs || []).length} 行`),
            h('pre', { className: 'fishchat-logs' }, (info.logs || []).join('\n') || '暂无日志')
          ),
          h('p', { className: 'fishchat-note' }, `数据目录：${info.dataDir}`)
        )
      )
    }

    return {
      inject: ['slots'],
      apply(ctx) {
        const slots = ctx.slots
        if (!slots) return
        const disposers = []
        disposers.push(slots.inject('settings.section', () => slots.register({
          name: 'settings.section',
          id: 'fishchat',
          order: 55,
          label: 'FishChat',
        }, FishChatSettings)))
        ctx.effect(() => () => {
          for (const dispose of disposers.reverse()) {
            try { if (typeof dispose === 'function') dispose() } catch (error) {}
          }
        }, 'fishchat.settings')
      },
    }
  },
})
