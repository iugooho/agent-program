#!/usr/bin/env node
/**
 * 实时聊天通道 50 并发压测（F 负责）。
 *
 * <p>压的是 B 的链路：JWT 握手 → STOMP CONNECT → SUBSCRIBE 行程/统计主题 → 持续收推送。
 * 用 Node 22 自带的 WebSocket 和 fetch，不引第三方依赖，CI 或本机都能直接跑。</p>
 *
 * 用法：
 *   node perf/ws-loadtest.mjs                                # 默认 50 连接、压 60 秒、连本机 8080
 *   node perf/ws-loadtest.mjs --duration 30 --topic /topic/trips/demo
 *   node perf/ws-loadtest.mjs --skip-http                    # 只压 WebSocket
 *   node perf/ws-loadtest.mjs --base http://192.168.1.10:8080 --connections 100
 *
 * 门槛（不达标退出码 1，可直接当门禁用）：连接成功率 ≥ 98%，握手 P95 ≤ 1500 ms，异常断开 ≤ 1。
 */
import { mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

/** 命令行参数解析：--key value / --flag 两种形式。 */
function parseArgs(argv) {
  const options = {
    base: process.env.PERF_BASE_URL ?? 'http://127.0.0.1:8080',
    connections: Number(process.env.PERF_CONNECTIONS ?? 50),
    duration: Number(process.env.PERF_DURATION ?? 60),
    topic: process.env.PERF_TOPIC ?? '/topic/stats/realtime',
    username: process.env.PERF_USERNAME ?? 'admin',
    password: process.env.PERF_PASSWORD ?? 'Admin123456',
    httpRounds: Number(process.env.PERF_HTTP_ROUNDS ?? 5),
    skipHttp: false,
    outDir: 'perf/reports'
  }
  for (let i = 2; i < argv.length; i += 1) {
    const key = argv[i]
    const value = argv[i + 1]
    switch (key) {
      case '--base': options.base = value; i += 1; break
      case '--connections': options.connections = Number(value); i += 1; break
      case '--duration': options.duration = Number(value); i += 1; break
      case '--topic': options.topic = value; i += 1; break
      case '--username': options.username = value; i += 1; break
      case '--password': options.password = value; i += 1; break
      case '--http-rounds': options.httpRounds = Number(value); i += 1; break
      case '--out': options.outDir = value; i += 1; break
      case '--skip-http': options.skipHttp = true; break
      default:
        if (key.startsWith('--')) {
          console.error(`未知参数：${key}`)
          process.exit(2)
        }
    }
  }
  return options
}

/** 分位数：输入毫秒数组，返回 P50/P95/P99，样本为空时给 0，避免报告里出现 NaN。 */
function percentiles(values) {
  if (values.length === 0) {
    return { count: 0, p50: 0, p95: 0, p99: 0, max: 0, avg: 0 }
  }
  const sorted = [...values].sort((a, b) => a - b)
  const at = (ratio) => sorted[Math.min(sorted.length - 1, Math.floor(ratio * sorted.length))]
  const sum = sorted.reduce((acc, value) => acc + value, 0)
  return {
    count: sorted.length,
    p50: at(0.5),
    p95: at(0.95),
    p99: at(0.99),
    max: sorted[sorted.length - 1],
    avg: sum / sorted.length
  }
}

/** 登录拿 accessToken；失败直接抛错，压测没有真实 token 就没有意义。 */
async function login({ base, username, password }) {
  const startedAt = performance.now()
  const response = await fetch(`${base}/api/v1/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ loginType: 'PASSWORD', username, password })
  })
  const latency = performance.now() - startedAt
  const payload = await response.json().catch(() => null)
  const token = payload?.data?.accessToken
  if (!response.ok || !token) {
    throw new Error(`登录失败：HTTP ${response.status} ${payload?.message ?? ''}`)
  }
  return { token, latency }
}

/** 拼 WebSocket 地址：/ws?token=xxx，与前端 statsBrokerUrl 的口径保持一致。 */
function wsUrl(base, token) {
  const url = new URL(base)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.pathname = '/ws'
  url.search = `?token=${encodeURIComponent(token)}`
  return url.toString()
}

const NUL = '\u0000'

/** 单个 STOMP 连接的完整生命周期：握手 → CONNECT → SUBSCRIBE → 收帧 → DISCONNECT。 */
function runConnection({ url, topic, index, deadline }) {
  return new Promise((resolve) => {
    const result = {
      index,
      connected: false,
      subscribed: false,
      connectMs: 0,
      messages: 0,
      bytes: 0,
      heartbeats: 0,
      closeCode: null,
      error: null
    }
    const startedAt = performance.now()
    const subscriptionId = `sub-${index}`
    let socket
    let handshakeTimer
    let settled = false

    const finish = () => {
      if (settled) {
        return
      }
      settled = true
      clearTimeout(handshakeTimer)
      try {
        socket?.close()
      } catch {
        // 已经关了就不用管
      }
      resolve(result)
    }

    try {
      socket = new WebSocket(url)
    } catch (error) {
      result.error = `构造失败：${error.message}`
      return finish()
    }

    // 单连接握手超时：5 秒连不上就算失败，别让整轮压测被一个僵尸连接拖住
    handshakeTimer = setTimeout(() => {
      if (settled || result.connected) {
        return
      }
      result.error = result.error ?? '握手超时（5000 ms）'
      finish()
    }, 5000)

    socket.addEventListener('open', () => {
      socket.send(
        `CONNECT\naccept-version:1.2\nheart-beat:10000,10000\nhost:localhost\n\n${NUL}`
      )
    })

    socket.addEventListener('message', (event) => {
      const raw = typeof event.data === 'string' ? event.data : ''
      result.bytes += raw.length
      // 服务端心跳是单独的换行帧，回一个换行表示自己也活着
      if (raw === '\n' || raw.trim() === '') {
        result.heartbeats += 1
        try {
          socket.send('\n')
        } catch {
          // 连接已断，忽略
        }
        return
      }
      for (const frame of raw.split(NUL)) {
        if (!frame.trim()) {
          continue
        }
        const command = frame.split('\n', 1)[0]
        if (command === 'CONNECTED') {
          result.connected = true
          result.connectMs = performance.now() - startedAt
          // 握手成功就把超时定时器撤掉，否则连接会在 5 秒时被误判成"超时"提前收尾
          clearTimeout(handshakeTimer)
          socket.send(`SUBSCRIBE\nid:${subscriptionId}\ndestination:${topic}\n\n${NUL}`)
          result.subscribed = true
          continue
        }
        if (command === 'MESSAGE') {
          result.messages += 1
          continue
        }
        if (command === 'ERROR') {
          result.error = frame.replace(/\n/g, ' ').slice(0, 200)
        }
      }
    })

    socket.addEventListener('error', () => {
      // undici 的 error 事件不带原因，只能记一个通用标记，具体看 closeCode
      result.error = result.error ?? 'socket error'
    })

    socket.addEventListener('close', (event) => {
      result.closeCode = event.code
      if (!result.connected) {
        result.error = result.error ?? `握手被拒（close ${event.code}）`
      }
      clearTimeout(handshakeTimer)
      // 服务端主动断开（例如订阅被拒）时提前结束，不用干等到超时
      finish()
    })

    // 到点主动断开：先发 DISCONNECT，再关 socket，模拟浏览器随手关页面
    setTimeout(() => {
      try {
        socket.send(`DISCONNECT\n\n${NUL}`)
      } catch {
        // 已经断开就算了
      }
      finish()
    }, Math.max(1000, deadline - performance.now()))
  })
}

/** REST 侧对照：50 并发拍大屏快照接口，看读接口在同样压力下的表现。 */
async function httpProbe({ base, token, rounds, connections }) {
  const latencies = []
  const statuses = new Map()
  const requests = []
  const path = '/api/v1/admin/stats/overview'
  for (let round = 0; round < rounds; round += 1) {
    for (let i = 0; i < connections; i += 1) {
      requests.push(
        (async () => {
          const startedAt = performance.now()
          try {
            const response = await fetch(`${base}${path}`, {
              headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' }
            })
            await response.arrayBuffer()
            latencies.push(performance.now() - startedAt)
            statuses.set(response.status, (statuses.get(response.status) ?? 0) + 1)
          } catch (error) {
            latencies.push(performance.now() - startedAt)
            statuses.set(`ERR ${error.name}`, (statuses.get(`ERR ${error.name}`) ?? 0) + 1)
          }
        })()
      )
    }
    await Promise.all(requests.splice(0))
  }
  const ok = statuses.get(200) ?? 0
  const throttled = statuses.get(429) ?? 0
  const serverErrors = [...statuses.entries()]
    .filter(([key]) => typeof key === 'number' && key >= 500)
    .reduce((acc, [, value]) => acc + value, 0)
  const networkErrors = [...statuses.entries()]
    .filter(([key]) => typeof key === 'string')
    .reduce((acc, [, value]) => acc + value, 0)
  const total = rounds * connections
  return {
    path,
    requests: total,
    ok,
    // 429 是限流器按预期工作，不算失败；真正要看的是 5xx 和连不上
    throttled,
    serverErrors,
    networkErrors,
    successRate: total === 0 ? 0 : (ok + throttled) / total,
    latency: percentiles(latencies),
    statuses: Object.fromEntries(statuses)
  }
}

async function main() {
  const options = parseArgs(process.argv)
  const startedAt = new Date()
  console.log(`压测目标：${options.base}｜连接数 ${options.connections}｜时长 ${options.duration}s｜主题 ${options.topic}`)

  const auth = await login(options)
  console.log(`登录成功，耗时 ${auth.latency.toFixed(0)} ms`)

  const url = wsUrl(options.base, auth.token)
  const deadline = performance.now() + options.duration * 1000
  const results = await Promise.all(
    Array.from({ length: options.connections }, (_, index) =>
      runConnection({ url, topic: options.topic, index, deadline })
    )
  )

  const connected = results.filter((item) => item.connected)
  const connectLatencies = connected.map((item) => item.connectMs)
  const messages = results.reduce((acc, item) => acc + item.messages, 0)
  const abnormalCloses = results.filter((item) => item.closeCode !== null && item.closeCode !== 1000 && item.closeCode !== 1005).length
  const errors = results.filter((item) => item.error).map((item) => item.error)
  const errorSummary = errors.reduce((acc, message) => {
    acc[message] = (acc[message] ?? 0) + 1
    return acc
  }, {})

  const wsReport = {
    concurrency: options.connections,
    durationSec: options.duration,
    topic: options.topic,
    successRate: connected.length / options.connections,
    connectLatency: percentiles(connectLatencies),
    messages,
    messagesPerConnection: connected.length === 0 ? 0 : messages / connected.length,
    heartbeats: results.reduce((acc, item) => acc + item.heartbeats, 0),
    abnormalCloses,
    errors: errorSummary
  }

  const httpReport = options.skipHttp
    ? null
    : await httpProbe({
        base: options.base,
        token: auth.token,
        rounds: options.httpRounds,
        connections: options.connections
      })

  const gates = [
    { name: 'WebSocket 连接成功率 ≥ 98%', pass: wsReport.successRate >= 0.98, actual: `${(wsReport.successRate * 100).toFixed(1)}%` },
    { name: '握手 P95 ≤ 1500 ms', pass: wsReport.connectLatency.p95 <= 1500, actual: `${Math.round(wsReport.connectLatency.p95)} ms` },
    { name: '异常断开 ≤ 1', pass: abnormalCloses <= 1, actual: `${abnormalCloses}` },
    ...(httpReport
      ? [
          {
            name: '快照接口 5xx 为 0',
            pass: httpReport.serverErrors === 0 && httpReport.networkErrors === 0,
            actual: `5xx ${httpReport.serverErrors}、连接失败 ${httpReport.networkErrors}`
          },
          {
            name: '快照接口 2xx+限流 ≥ 99%',
            pass: httpReport.successRate >= 0.99,
            actual: `${(httpReport.successRate * 100).toFixed(1)}%（限流 ${httpReport.throttled}）`
          }
        ]
      : [])
  ]

  const report = {
    generatedAt: startedAt.toISOString(),
    base: options.base,
    loginMs: Number(auth.latency.toFixed(1)),
    websocket: wsReport,
    http: httpReport,
    gates
  }

  mkdirSync(options.outDir, { recursive: true })
  const stamp = startedAt.toISOString().replace(/[:.]/g, '-').slice(0, 19)
  const jsonPath = join(options.outDir, `ws-load-${stamp}.json`)
  writeFileSync(jsonPath, `${JSON.stringify(report, null, 2)}\n`, 'utf8')

  const line = (label, value) => console.log(`${label.padEnd(22, ' ')}${value}`)
  console.log('\n—— WebSocket ——')
  line('连接成功率', `${(wsReport.successRate * 100).toFixed(1)}%（${connected.length}/${options.connections}）`)
  line('握手 P50/P95/P99', `${Math.round(wsReport.connectLatency.p50)} / ${Math.round(wsReport.connectLatency.p95)} / ${Math.round(wsReport.connectLatency.p99)} ms`)
  line('收到消息', `${messages} 条（单连接 ${wsReport.messagesPerConnection.toFixed(1)} 条）`)
  line('心跳帧', `${wsReport.heartbeats}`)
  line('异常断开', `${abnormalCloses}`)
  if (Object.keys(errorSummary).length > 0) {
    console.log('错误分布：')
    for (const [message, count] of Object.entries(errorSummary)) {
      console.log(`  ${count} 次 · ${message}`)
    }
  }

  if (httpReport) {
    console.log('\n—— REST 快照接口 ——')
    line('请求数/2xx+限流', `${httpReport.requests} / ${(httpReport.successRate * 100).toFixed(1)}%`)
    line('限流命中/5xx/连接失败', `${httpReport.throttled} / ${httpReport.serverErrors} / ${httpReport.networkErrors}`)
    line('P50/P95/P99', `${Math.round(httpReport.latency.p50)} / ${Math.round(httpReport.latency.p95)} / ${Math.round(httpReport.latency.p99)} ms`)
    console.log(`状态码分布：${JSON.stringify(httpReport.statuses)}`)
  }

  console.log('\n—— 门禁 ——')
  for (const gate of gates) {
    console.log(`${gate.pass ? 'PASS' : 'FAIL'}  ${gate.name}（实测 ${gate.actual}）`)
  }
  console.log(`\n报告已写入：${jsonPath}`)

  if (gates.some((gate) => !gate.pass)) {
    process.exit(1)
  }
}

main().catch((error) => {
  console.error(`压测中断：${error.message}`)
  process.exit(1)
})
