#!/usr/bin/env node
/**
 * Lighthouse 报告汇总：把 lhci 归档目录里的 manifest.json 转成一段 Markdown，
 * 直接贴到 PR 评论或 GitHub Actions 的 Job Summary 里，评审不用点开一堆 HTML 才知道有没有掉分。
 *
 * 用法：node perf/summarize-lighthouse.mjs [归档目录]
 *      默认读 perf/reports/lighthouse，输出到 stdout；找不到报告时以退出码 1 结束。
 */
import { readFileSync, existsSync } from 'node:fs'
import { join, resolve, isAbsolute } from 'node:path'

/** 与 lighthouserc.json 的 assert 门槛保持一致，改门槛时两边一起改。 */
const GATES = {
  performance: 0.85,
  accessibility: 0.9,
  'best-practices': 0.9,
  seo: 0.9
}

const archiveDir = resolve(process.argv[2] ?? 'perf/reports/lighthouse')
const manifestPath = join(archiveDir, 'manifest.json')

if (!existsSync(manifestPath)) {
  console.error(`没有找到 Lighthouse 归档：${manifestPath}`)
  process.exit(1)
}

// lhci 不同版本的 manifest 有数组和 { runs: [] } 两种写法，都兼容
const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'))
const runs = Array.isArray(manifest) ? manifest : (manifest.runs ?? [])

// 同一个 URL 只留一行：优先取代表结果，没有代表结果就取第一条
const byUrl = new Map()
for (const run of runs) {
  const current = byUrl.get(run.url)
  if (!current || run.isRepresentativeRun) {
    byUrl.set(run.url, run)
  }
}

const readLhr = (run) => {
  const path = isAbsolute(run.jsonPath) ? run.jsonPath : join(archiveDir, run.jsonPath)
  return JSON.parse(readFileSync(path, 'utf8'))
}

const rows = [...byUrl.values()].map((run) => {
  const lhr = readLhr(run)
  const scores = Object.fromEntries(
    Object.entries(GATES).map(([key, gate]) => {
      const score = lhr.categories?.[key]?.score ?? 0
      return [key, `${(score * 100).toFixed(0)}${score >= gate ? '' : ' ⚠'}${gate === GATES.seo ? '' : ''}`]
    })
  )
  return {
    url: run.url,
    scores,
    metrics: {
      fcp: lhr.audits?.['first-contentful-paint']?.numericValue,
      lcp: lhr.audits?.['largest-contentful-paint']?.numericValue,
      tbt: lhr.audits?.['total-blocking-time']?.numericValue,
      cls: lhr.audits?.['cumulative-layout-shift']?.numericValue
    },
    bundle: lhr.audits?.['total-byte-weight']?.numericValue
  }
})

const ms = (value) => (typeof value === 'number' ? `${Math.round(value)} ms` : '-')
const kb = (value) => (typeof value === 'number' ? `${Math.round(value / 1024)} KB` : '-')
const fixed = (value) => (typeof value === 'number' ? value.toFixed(3) : '-')

const lines = [
  '### Lighthouse 页面效率报告',
  '',
  '| 页面 | 性能 | 可访问性 | 最佳实践 | SEO | FCP | LCP | TBT | CLS | 首屏总量 |',
  '| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |',
  ...rows.map(
    (row) =>
      `| ${row.url} | ${row.scores.performance} | ${row.scores.accessibility} | ${row.scores['best-practices']} | ${row.scores.seo} | ${ms(row.metrics.fcp)} | ${ms(row.metrics.lcp)} | ${ms(row.metrics.tbt)} | ${fixed(row.metrics.cls)} | ${kb(row.bundle)} |`
  ),
  '',
  `门槛：性能 ≥ ${GATES.performance * 100}、可访问性 ≥ ${GATES.accessibility * 100}、最佳实践 ≥ ${GATES['best-practices'] * 100}、SEO ≥ ${GATES.seo * 100}（SEO 只告警）；LCP ≤ 2500 ms、TBT ≤ 200 ms、CLS ≤ 0.1。`,
  `完整 HTML / JSON 归档：\`${archiveDir}\``
]

process.stdout.write(`${lines.join('\n')}\n`)
