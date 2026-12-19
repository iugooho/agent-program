import { afterEach, describe, expect, it, vi } from 'vitest'

import { wsBrokerUrl } from '@/realtime/broker'

describe('WebSocket broker address', () => {
  afterEach(() => {
    vi.unstubAllEnvs()
  })

  it('默认使用当前页面的同源地址，不再写死后端端口', () => {
    vi.stubEnv('VITE_WS_BASE_URL', '')
    const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws'

    expect(wsBrokerUrl('token with space')).toBe(
      `${scheme}://${window.location.host}/ws?token=token%20with%20space`
    )
  })

  it('需要用独立后端地址时可由 VITE_WS_BASE_URL 覆盖', () => {
    vi.stubEnv('VITE_WS_BASE_URL', 'wss://api.example.test/')

    expect(wsBrokerUrl('abc')).toBe('wss://api.example.test/ws?token=abc')
  })
})
