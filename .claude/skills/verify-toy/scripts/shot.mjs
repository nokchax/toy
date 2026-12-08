// verify-toy 용 화면 캡처: 설치된 Google Chrome 을 Playwright(playwright-core)로 띄워 페이지를 열고
// 스크린샷 · ARIA 스냅샷 · 막은 요청 목록을 남긴다. 127.0.0.1 밖으로 나가는 요청(웹 폰트 등)은 모두 막는다.
//
// 사용: node shot.mjs <url> <출력 접두어> [폭=430] [높이=932] [누를 CSS 선택자]
//   → <접두어>.png (전체 페이지), <접두어>.aria.txt, <접두어>.blocked.txt
//   선택자를 주면 그것을 누른 뒤 보이는 화면(뷰포트)만 찍는다 (누른 뒤 어디로 이동 · 강조됐는지 보려는 것)
import { chromium } from 'playwright-core'
import { writeFileSync } from 'node:fs'

const [url, out, width = '430', height = '932', click] = process.argv.slice(2)
if (!url || !out) {
  console.error('usage: node shot.mjs <url> <out-prefix> [width] [height]')
  process.exit(2)
}

const browser = await chromium.launch({ channel: 'chrome', headless: true })
const blocked = []
try {
  const context = await browser.newContext({ viewport: { width: Number(width), height: Number(height) }, locale: 'ko-KR', timezoneId: 'Asia/Seoul' })
  await context.route('**/*', (route) => {
    const host = new URL(route.request().url()).hostname
    if (host === '127.0.0.1' || host === 'localhost') return route.continue()
    blocked.push(route.request().url())
    return route.abort()
  })
  const page = await context.newPage()
  const response = await page.goto(url, { waitUntil: 'load' })
  await page.waitForTimeout(500)
  if (click) {
    await page.locator(click).first().click()
    // 강조 애니메이션(1.2초)이 끝난 뒤 상태를 찍는다
    await page.waitForTimeout(1500)
  }
  console.log(`status ${response?.status()} final ${page.url()} title ${await page.title()}${click ? ` clicked ${click}` : ''}`)
  await page.screenshot({ path: `${out}.png`, fullPage: !click })
  writeFileSync(`${out}.aria.txt`, await page.locator('body').ariaSnapshot())
} finally {
  writeFileSync(`${out}.blocked.txt`, blocked.join('\n') + (blocked.length ? '\n' : ''))
  await browser.close()
}
