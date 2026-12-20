// Run against two generated blank kits in FIELD_LETTERS/P1 and FIELD_LETTERS/P4.
// Browser data stays in an offline temporary context and never enters a real profile.
const {test, before, after} = require('node:test')
const assert = require('node:assert/strict')
const {chromium} = require('playwright-core')
const {pathToFileURL} = require('node:url')
const fs = require('node:fs')
const path = require('node:path')
const root = process.env.FIELD_LETTERS
assert(root, 'Set FIELD_LETTERS to the parent of the P1 and P4 blank test kits')
const kit = (id, name) => pathToFileURL(path.resolve(root, id, name+'.html')).href
const sample = csv => ({name:'synthetic.csv', mimeType:'text/csv', buffer:Buffer.from(csv)})
const errors = []
let browser, context
before(async () => {
  browser = await chromium.launch({executablePath:process.env.FIELD_CHROME,headless:true,
    args:['--mute-audio','--disable-background-networking']})
  context = await browser.newContext({offline:true, viewport:{width:360,height:720}})
  context.setDefaultTimeout(5000)
  context.on('page', page => {
    page.on('pageerror', e => errors.push(e.message))
    page.on('request', req => { if (/^https?:/.test(req.url())) errors.push(req.url()) })
  })
})
after(async () => {
  await context?.close()
  await browser?.close()
  assert.deepEqual(errors,[])
})

test('reader switches scenes without seeing labels or listening targets', async () => {
  const page = await context.newPage()
  for (const id of ['P1','P4']) {
    await page.goto(kit(id,'02 播报稿'))
    assert.deepEqual(await page.evaluate(() => [speakers,DATA.labels,DATA.meta,DATA.lines.length]),
      [[id],undefined,undefined,16])
    for (const group of ['0','1']) {
      await page.selectOption('#scene',group)
      assert.equal(await page.locator('#list button').count(),8)
      await page.locator('#list button').last().click()
      assert.equal(await page.textContent('#serial'),'8 / 8')
      assert.equal(await page.isDisabled('#next'), true)
      assert(await page.evaluate(() => document.documentElement.scrollWidth<=innerWidth))
    }
  }
  await page.close()
})

test('separate drafts and exports survive a rejected cross-speaker handoff', async () => {
  const page = await context.newPage()
  await page.goto(kit('P1','01 现场记录'))
  const key1 = await page.evaluate(() => key)
  assert.deepEqual(await page.evaluate(() => [DATA.meta.length, DATA.labels, DATA.lines]),[16,undefined,undefined])
  await page.fill('#memo','private synthetic note')
  for (let i=0;i<16;i++){
    await page.locator('[data-block=A] .choices button').last().click()
    await page.locator('[data-block=B] .choices button').first().click()
    if (i<15) await page.click('#next')
  }
  const [file]=await Promise.all([page.waitForEvent('download'),page.click('#share')])
  assert.match(file.suggestedFilename(),/P1-去备注-16组/)
  const csv=fs.readFileSync(await file.path(),'utf8')
  assert(!csv.includes('private synthetic note'))
  assert(await page.evaluate(text => verify(parse(text),true,true).every(r => r.join('|')==='无||自动||'),csv))
  await page.goto(kit('P4','01 现场记录'))
  assert.notEqual(await page.evaluate(() => key),key1)
  await page.fill('#memo','other synthetic note')
  await page.setInputFiles('#pick',sample(csv))
  await page.waitForFunction(() => el('toast').textContent.includes('未知编号'))
  assert.equal(await page.inputValue('#memo'),'other synthetic note')
  await page.goto(kit('P1','01 现场记录'))
  assert.equal(await page.evaluate(() => rows[0][4]),'private synthetic note')
  await page.goto(kit('P1','03 配对评分'))
  await page.setInputFiles('#pick',sample(csv))
  await page.waitForSelector('#summary table')
  assert.match(await page.textContent('#n'),/P1.*16 条录音.*32 次回放/)
  assert.deepEqual(await page.locator('#summary tbody tr').first().locator('td').allTextContents(),
    ['全部','A','8','0','0','8','0.0%','8','0','0','8'])
  assert.equal(await page.locator('#summary tbody tr').count(),14)
  assert(!/NaN|undefined|private synthetic/.test(await page.textContent('#results')))
  await page.goto(kit('P4','03 配对评分'))
  await page.setInputFiles('#pick',sample(csv))
  await page.waitForFunction(() => el('source').textContent.includes('未评分'))
  assert(await page.isHidden('#results'))
  await page.close()
})
