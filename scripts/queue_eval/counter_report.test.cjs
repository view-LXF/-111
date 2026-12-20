// Optional browser checks. Generate the report first. The test reads only the synthetic archive.
const {test} = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const {pathToFileURL} = require('node:url')
const {chromium} = require('playwright-core')

const fixtures = [
  // group, clips, distinct lines, pairs, true calls, [old hits, new hits, old false alerts, changed outcomes]
  ['initial',88,44,168,40,[13,18,18,28],[32,40,32,40]],
  ['followup',90,30,150,30,[9,15,25,31],[24,30,48,54]],
  ['challenge',114,38,174,54,[18,24,20,26],[48,54,48,78]]
]

test('offline comparison keeps full denominators, keyboard focus and filtered exports', async t => {
  const file = path.resolve(process.env.COUNTER_REPORT || 'build/mobile/叫号对照.html')
  const browser = await chromium.launch({executablePath:process.env.FIELD_CHROME,headless:true,
    args:['--mute-audio','--disable-background-networking']})
  t.after(() => browser.close())
  const context = await browser.newContext({offline:true})
  const page = await context.newPage(), errors = []
  page.on('pageerror', e => errors.push(e.message))
  page.on('request', req => { if (/^https?:/.test(req.url())) errors.push(req.url()) })
  page.setDefaultTimeout(10000)
  await page.goto(pathToFileURL(file).href)
  const count = () => page.evaluate(() => filtered.length)
  const headings = () => page.locator('#stats h3 strong').allTextContents()
  const download = async () => {
    const [download] = await Promise.all([page.waitForEvent('download'),page.click('#download')])
    const csv = fs.readFileSync(await download.path(),'utf8')
    assert.ok(csv.startsWith('\uFEFF'))
    return csv.trim().split(/\r?\n/).slice(1)
  }
  const row = page.locator('#rows summary').first()
  for (const width of [1280,768,390,320]) {
    await page.setViewportSize({width,height:800})
    for (const open of [true,false]) {
      await row.click()
      assert.equal(await page.locator('#rows dl').first().isVisible(),open)
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    }
  }

  for (const [key,clips,lines,n,pos,audio,text] of fixtures) {
    await page.click('[data-group='+key+']')
    for (const [mode,[old,now,falseOld,changed]] of [['audio',audio],['text',text]]) {
      await page.selectOption('#mode',mode)
      const expected = [old+' / '+pos+' → '+now+' / '+pos,falseOld+' / '+(n-pos)+' → 0 / '+(n-pos)]
      assert.deepEqual(await headings(),expected)
      assert.equal(await count(),n)
      const unit = mode==='audio' ? clips+' 份音频' : lines+' 句不同原文'
      assert.ok((await page.textContent('#count')).includes(unit))
      assert.equal((await download()).length,n)
      await page.click('#next')
      assert.match(await page.textContent('#page'),/第 2 /)
      await page.click('#prev')
      await page.selectOption('#out','change')
      assert.equal(await count(),changed)
      assert.equal((await download()).length,changed)
      await page.selectOption('#out','lost')
      assert.equal(await count(),pos-now)
      await page.selectOption('#out','mistake')
      assert.equal(await count(),0)
      assert.ok(await page.isDisabled('#download'))
      assert.deepEqual(await headings(),expected)
      await page.click('#reset')
    }
  }
  await page.selectOption('#mode','audio')
  await page.fill('#search','b53')
  await page.selectOption('#kind','call')
  await page.selectOption('#voice','Yaoyao')
  assert.equal(await count(),1)
  await page.focus('#reset')
  await page.keyboard.press('Tab')
  assert.ok(await row.evaluate(el => el.matches(':focus-visible') && parseFloat(getComputedStyle(el).outlineOffset)<0))
  await page.keyboard.press('Enter')
  assert.ok(await page.locator('#rows dl').first().isVisible())
  const exported = await download()
  assert.equal(exported.length,1)
  assert.match(exported[0],/"v1_53_B","Yaoyao","B53"/)
  await page.click('#learn')
  assert.ok(await page.evaluate(() => document.querySelector('#method').open))
  assert.deepEqual(errors,[])
})
