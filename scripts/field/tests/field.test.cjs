// Run against an isolated, freshly built kit. Fixtures never enter a participant's profile.
const { test, before, after, beforeEach, afterEach } = require('node:test')
const assert = require('node:assert/strict')
const path = require('node:path')
const fs = require('node:fs')
const os = require('node:os')
const { execFileSync } = require('node:child_process')
const { pathToFileURL } = require('node:url')
const { chromium } = require('playwright-core')

const dir = process.env.FIELD_KIT
assert(dir, 'Set FIELD_KIT to the generated kit directory')
const url = name => pathToFileURL(path.resolve(dir, name + '.html')).href
const record = url('01 现场记录')
const score = url('03 配对评分')
const sample = text => ({name: 'test-only.csv', mimeType: 'text/csv', buffer: Buffer.from(text)})
async function download(button) {
  const [file] = await Promise.all([page.waitForEvent('download'), page.click(button)])
  return fs.readFileSync(await file.path(), 'utf8')
}
function cliScore(csv) {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'field-test-'))
  const input = path.join(temp, 'test-only.csv')
  try {
    fs.writeFileSync(input, csv)
    return execFileSync(process.env.PYTHON || 'python', [
      '-B', '-X', 'utf8', path.resolve(dir, 'field-trials.py'), '--score', input
    ], {encoding: 'utf8'}).replaceAll('\r\n', '\n')
  } finally {
    fs.unlinkSync(input)
    fs.rmdirSync(temp)
  }
}
let browser, context, page, errors

before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.FIELD_CHROME,
    headless: true, args: ['--mute-audio', '--disable-background-networking']
  })
})
beforeEach(async () => {
  context = await browser.newContext({offline: true, viewport: {width: 360, height: 640}})
  context.setDefaultTimeout(3000)
  errors = []
  context.on('page', p => {
    p.on('pageerror', e => errors.push(e.message))
    p.on('request', r => { if (/^https?:/.test(r.url())) errors.push(r.url()) })
  })
  page = await context.newPage()
})
afterEach(async () => {
  await context.close()
  assert.deepEqual(errors, [])
})
after(async () => { await browser?.close() })

test('frozen plan, empty backup and role separation stay intact', async () => {
  await page.goto(record)
  const csv = fs.readFileSync(path.join(dir, '备用表格', '现场记录.csv'), 'utf8')
  const plan = await page.evaluate(csv => {
    const records = verify(parse(csv), false, true)
    return [key, DATA.labels, DATA.lines, records.length, records.every(r => r.every(v => v === ''))]
  }, csv)
  assert.deepEqual(plan, ['eg-rec-d47abda35e0406f4', undefined, undefined, 144, true])
  await page.goto(url('02 播报稿'))
  assert(await page.evaluate(() => !DATA.labels && !DATA.meta && DATA.lines.length === 144))
})

test('an older tab cannot overwrite another tab’s recorded trial by navigating', async () => {
  await page.goto(record)
  const other = await context.newPage()
  await other.goto(record)
  await page.fill('#memo', 'test-only')
  await other.click('#next')
  assert.equal(await page.evaluate(() => JSON.parse(localStorage.getItem(key)).table[1][9]), 'test-only')
  await other.fill('#memo', 'second-tab')
  assert.match(await other.innerText('#warning'), /暂停保存/)
  await other.locator('summary').click()
  other.on('dialog', d => d.accept())
  await other.click('#erase')
  assert.equal(await page.evaluate(() => JSON.parse(localStorage.getItem(key)).table[1][9]), 'test-only')
  assert.equal(await other.inputValue('#memo'), 'second-tab')
})

test('a nine-digit paste is rejected instead of recording a truncated time', async () => {
  await page.goto(record)
  await page.click('[data-block=A] button:first-child')
  await page.fill('[data-block=A] input', '123456789')
  assert.equal(await page.evaluate(() => rows[0][1]), '')
})

test('canceling an accidental change to 无 preserves the measured latency', async () => {
  await page.goto(record)
  await page.click('[data-block=A] button:first-child')
  await page.fill('[data-block=A] input', '390')
  await page.click('[data-block=A] .choices button:last-child')
  assert.deepEqual(await page.evaluate(() => rows[0].slice(0,2)), ['自动', '390'])
  page.once('dialog', d => d.accept())
  await page.click('[data-block=A] .choices button:last-child')
  assert.deepEqual(await page.evaluate(() => rows[0].slice(0,2)), ['无', ''])
})

test('clearing one mistaken round leaves its partner and note intact after reload', async () => {
  await page.goto(record)
  await page.click('[data-block=A] .choices button:first-child')
  await page.fill('[data-block=A] input', '0')
  await page.click('[data-block=B] .choices button:last-child')
  await page.fill('#memo', 'test-only')
  page.once('dialog', d => d.accept())
  await page.getByRole('button', {name:'撤回 B 轮'}).click()
  await page.reload()
  assert.deepEqual(await page.evaluate(() => rows[0]), ['自动','0','','','test-only'])
  assert.equal(await page.innerText('#count'), '已完成 0 / 144 组')
})

test('on mobile, next trial brings its identifier and target into view', async () => {
  await page.goto(record)
  await page.locator('#next').evaluate(b => b.scrollIntoView())
  await page.click('#next')
  for(const id of ['code','keyword']) {
    const box = await page.locator('#' + id).boundingBox()
    assert(box.y >= 0 && box.y + box.height < 640, id + ' is off screen')
  }
})

test('mobile reading list returns to the selected script', async () => {
  await page.goto(url('02 播报稿'))
  await page.click('#list button:last-child')
  assert.equal(await page.innerText('#id'), 'S1-P1-12')
  assert((await page.locator('#id').boundingBox()).y >= 0)
})

test('record layout keeps trial labels and the full latency in view across widths', async () => {
  await page.goto(record)
  await page.click('[data-block=A] .choices button:first-child')
  await page.fill('[data-block=A] input', '12345678')
  for (const width of [320, 360, 390, 505, 691, 948, 966, 1280]) {
    await page.setViewportSize({width, height: 800})
    const fits = await page.evaluate(() => {
      const fields = document.querySelectorAll('.ticket, .pass, .measure, .latency input, .pass h3')
      return document.documentElement.scrollWidth <= innerWidth &&
        [...fields].every(el => el.scrollWidth <= el.clientWidth + 1)
    })
    assert(fits, 'fields overflow at width ' + width)
  }
})

async function beginDelayedImport() {
  const csv = await page.evaluate(() => {
    const read = File.prototype.arrayBuffer
    File.prototype.arrayBuffer = function() {
      File.prototype.arrayBuffer = read
      return new Promise(resolve => {
        window.resumeRead = async () => {
          resolve(await read.call(this))
          await new Promise(done => setTimeout(done, 0))
        }
      })
    }
    return writeCsv(tableFor(DATA.meta.map(() => ['无','','无','','test-only'])))
  })
  await page.setInputFiles('#pick', sample(csv))
}

test('an older pending import cannot restore scores after a rejected import', async () => {
  await page.goto(score)
  await beginDelayedImport()
  await page.setInputFiles('#pick', sample('bad header'))
  await page.waitForFunction(() => el('toast').textContent.includes('表头'))
  await page.evaluate(() => window.resumeRead())
  assert(await page.isHidden('#results'))
  assert.equal(await page.locator('#out').count(), 0)
})

for (const control of ['#erase', '#clear', '[data-block=A] .undo']) {
  test('a pending import cannot restore notes or results after ' + control, async () => {
    await page.goto(record)
    await page.click('[data-block=A] .choices button:first-child')
    if (control === '#erase') await page.locator('summary').click()
    await beginDelayedImport()
    page.once('dialog', d => d.accept())
    await page.click(control)
    await page.evaluate(() => window.resumeRead())
    assert.equal(await page.innerText('#count'), '已完成 0 / 144 组')
    await page.reload()
    assert(await page.evaluate(() => rows.every(row => row.every(value => !value))))
  })
}

test('AB and BA keyboard entry, storage and CSV preserve literal notes and columns', async () => {
  await page.goto(record)
  const notes = ['=test-only,"甲"\n乙', "'+test-only", '@' + '字'.repeat(239)]
  for (const [i, note] of notes.entries()) {
    const order = await page.evaluate(i => { jump(i); return META[i][4] }, i)
    await page.locator('#memo').blur()
    await page.keyboard.press('1')
    await page.keyboard.press('8')
    await page.fill('[data-block=B] input', '0')
    await page.fill('#memo', note)
    const expected = order === 'AB' ? ['自动','','核对','0'] : ['核对','','自动','0']
    assert.deepEqual(await page.evaluate(() => rows[index]), [...expected, note])
  }
  const stored = await page.evaluate(() => rows)
  await page.reload()
  assert.deepEqual(await page.evaluate(() => rows), stored)
  const csv = await download('#export')
  assert(csv.startsWith('\uFEFF'))
  assert(csv.includes("\"'=test-only"))
  await page.fill('#memo', 'changed')
  page.once('dialog', d => d.accept())
  await page.setInputFiles('#pick', sample(csv))
  await page.waitForFunction(() => el('toast').textContent.includes('导入成功'))
  assert.deepEqual(await page.evaluate(() => rows), stored)
  assert.equal(await download('#export'), csv)
})

test('a no-notes handoff preserves both arms, incomplete rows and the private backup', async () => {
  await page.goto(record)
  await page.evaluate(() => {
    rows[0]=['自动','0','无','','test-only, one']
    rows[1]=['核对','800','','','test-only, two']
    save()
  })
  const before = await download('#export')
  assert(before.includes('test-only'))
  assert((await page.textContent('#toast')).includes('备份含备注'))
  const clean = await download('#share')
  assert((await page.textContent('#toast')).includes('已去除备注'))
  assert(!clean.includes('test-only'))
  const read = await page.evaluate(csv => verify(parse(csv),false,true),clean)
  assert.deepEqual(read[0],['自动','0','无','',''])
  assert.deepEqual(read[1],['核对','800','','',''])
  assert.equal(read.length,144)
  assert.equal(await download('#export'),before)
})

test('rejected or canceled replacements leave existing progress intact', async () => {
  await page.goto(record)
  await page.fill('#memo', 'keep-this')
  const blank = fs.readFileSync(path.join(dir, '备用表格', '现场记录.csv'), 'utf8')
  await page.setInputFiles('#pick', sample(blank.replace('S1-P1-02', 'S1-P1-01')))
  await page.waitForFunction(() => el('toast').textContent.includes('重复'))
  const dialog = page.waitForEvent('dialog')
  const pending = page.setInputFiles('#pick', sample(blank))
  await (await dialog).dismiss()
  await pending
  await page.reload()
  assert.equal(await page.inputValue('#memo'), 'keep-this')
})

test('storage failure keeps the page exportable and never reports a failed erase as success', async () => {
  await page.addInitScript(() => {
    const fail = () => { throw new DOMException('test-only') }
    Storage.prototype.setItem = fail
    Storage.prototype.removeItem = fail
  })
  await page.goto(record)
  await page.fill('#memo', 'memory-only')
  assert(await page.isVisible('#warning'))
  const canLeave = () => page.evaluate(() => window.dispatchEvent(new Event('beforeunload', {cancelable:true})))
  assert.equal(await canLeave(), false)
  await page.locator('summary').click()
  page.once('dialog', d => d.accept())
  await page.click('#erase')
  assert.match(await page.innerText('#toast'), /无法清除/)
  assert((await download('#export')).includes('memory-only'))
  assert.equal(await canLeave(), true)
})

test('incomplete, misplaced or invalid outcome and latency fields cannot score', async () => {
  await page.goto(score)
  for (const [column, value, message] of [
    [5, '', '为空'], [7, '', '为空'], [5, ' ', '为空'], [6, '1', '延时'],
    [8, '123456789', '延时'], [8, '-1', '延时'], [4, 'XX', '顺序']
  ]) {
    const csv = await page.evaluate(([column, value]) => {
      const data = tableFor(DATA.meta.map(() => ['无','','自动','','test-only']))
      data.at(-1)[column] = value
      return writeCsv(data)
    }, [column, value])
    await page.setInputFiles('#pick', sample(csv))
    await page.waitForFunction(msg => !el('toast').hidden && el('toast').textContent.includes(msg), message)
    assert((await page.innerText('#source')).includes('未评分。'))
    assert((await page.innerText('#source')).includes(message))
    assert(await page.isHidden('#results'))
    assert.equal(await page.locator('#out').count(), 0)
  }
})

test('both scorers enforce the same eight-digit limit in either arm', async () => {
  await page.goto(score)
  for (const column of [6, 8]) {
    const csv = await page.evaluate(column => {
      const rows = tableFor(DATA.meta.map(() => ['自动','','核对','','']))
      rows.at(-1)[column] = '99999999'
      return writeCsv(rows)
    }, column)
    assert.doesNotThrow(() => cliScore(csv))
    await page.setInputFiles('#pick', sample(csv))
    await page.waitForSelector('#summary table')
    const tooLong = csv.replace('99999999', '100000000')
    assert.throws(() => cliScore(tooLong), /毫秒/)
    await page.setInputFiles('#pick', sample(tooLong))
    await page.waitForFunction(() => el('toast').textContent.includes('延时'))
    assert(await page.isHidden('#results'))
  }
})

test('shuffled pairs, measured zero and missing times match the Python scorer by scene and arm', async () => {
  await page.goto(score)
  // Synthetic validation fixture in a temporary directory. Never bundled with the study.
  const csv = await page.evaluate(() => {
    const input = DATA.meta.map((_, i) => [
      i % 3 === 0 ? '无' : '自动', i % 3 === 0 || i % 7 === 0 ? '' : String((i < 48 ? 10 : 10000000) + i),
      i % 5 === 0 ? '自动' : '核对', i < 48 && DATA.labels[i] === '正' ? '0' : '', 'test-only'
    ])
    const [header, ...pairs] = tableFor(input)
    return writeCsv([header, ...pairs.reverse()])
  })
  const cli = cliScore(csv)
  await page.setInputFiles('#pick', sample(csv))
  await page.waitForSelector('#summary table')
  assert(!(await page.textContent('#results')).includes('test-only'), 'scores must omit private notes')
  const summary = await download('#out')
  assert(!summary.includes('test-only'), 'the score export must omit private notes')
  const out = await page.evaluate(text => parse(text), summary)
  const byRange = cli.trim().split('\n\n')
  assert.equal(byRange.length, 4)
  const times = out.filter(r => r.length === 5 && ['A','B'].includes(r[1]))
  assert.equal(times.length, 8)
  assert.deepEqual(times[1].slice(2), ['24 / 72', '0', '0'])
  assert.deepEqual(times[5].slice(2), ['0 / 24', '—', '—'])
  for (const [i, row] of out.slice(1, 9).entries()) {
    const [name, rule, n, automatic, review, missed, rate, m, fa, fr, quiet] = row
    const group = byRange[Math.floor(i / 2)]
    assert(group.startsWith(name + ' | 正 ' + n + ' 负 ' + m))
    assert(group.includes(rule + ' | 自动 ' + automatic + ' 核对 ' + review + ' 漏检 ' + missed +
      ' 提示覆盖 ' + rate + ' | 误自动 ' + fa + ' 误核对 ' + fr))
    assert.equal(+fa + +fr + +quiet, +m)
    const [, , coverage, median, p95] = times[i]
    const next = group.split(rule + ' | 自动 ')[1].split('\n')[1]
    if (median === '—') assert(!next?.includes('正样本延迟'))
    else assert.equal(next, '  正样本延迟 n=' + coverage.replace(' / ', '/') + ' 中位数 ' + median + ' ms P95 ' + p95 + ' ms')
  }
  assert.equal(out.at(-144)[0], 'S1-P1-01')
  assert.equal(out.at(-1)[0], 'S3-P4-12')
})
