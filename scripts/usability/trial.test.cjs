// Offline browser tests only. All input is generated in a temporary profile.
const {test}=require('node:test'),assert=require('node:assert/strict')
const {chromium}=require('playwright-core')
const path=require('node:path'),fs=require('node:fs/promises'),{pathToFileURL}=require('node:url')
const bin=process.env.FIELD_CHROME||'C:/Program Files/Google/Chrome/Application/chrome.exe'
const url=pathToFileURL(path.resolve(__dirname,'现场试用.html')).href
const pic=process.env.FIELD_SHOTS
test('现场试用全程离线',async t=>{
 const b=await chromium.launch({executablePath:bin,headless:true,args:['--mute-audio']})
 try{
 const context=await b.newContext({offline:true,acceptDownloads:true})
 const p=await context.newPage(), errors=[], remote=[]
 p.on('pageerror',e=>errors.push(e.message))
 p.on('request',r=>{if(/^https?:/.test(r.url()))remote.push(r.url())})
 p.setDefaultTimeout(3500)
 const shot=async name=>{if(pic)await p.screenshot({path:path.join(pic,'trial-'+name+'.png')})}
 const click=id=>p.click('#'+id)
 const next=()=>click('forward')
 const download=async id=>{const promise=p.waitForEvent('download');await click(id);const f=await promise;return fs.readFile(await f.path(),'utf8')}
 const importJson=async obj=>p.setInputFiles('#pick',{name:'test.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(obj))})
 const fill=async (code,hash,pub,second=false)=>{
   if(!second){await p.fill('#code',code);await p.fill('#until','2099-12-19')}
   else await p.fill('#revision','测试用的变动，不能写入结果')
   await p.fill('#build',hash)
   await p.check('#consent')
   if(pub)await p.check('#publish')
   await next()
 }
 const task=async indexes=>{
  await p.selectOption('#source',{index:1})
  await p.selectOption('#need',{index:1})
  await p.fill('#story','仅为构造的测试笔记 <h2>sample</h2>')
  await next()
  for(const [i,j] of indexes.entries())await p.locator('input[name=task'+i+']').nth(j).check()
  await next()
  await p.selectOption('#priority',{index:2})
  await p.fill('#feedback','内部笔记 <b>F</b>')
  await p.check('#clean')
  await next()
 }
 await p.goto(url)
 assert.deepEqual(errors,[])
 await t.test('空表的知情同意、手机和桌面适配',async()=>{
  assert.equal(await p.innerText('#counter'),'0')
  for(const w of [1280,840,551,390,320]){
   await p.setViewportSize({width:w,height:920})
   assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'overflow at '+w)
   if(w===1280||w===390)await shot(w)
  }
  await click('view');assert(await p.isDisabled('#report'));assert(await p.isDisabled('#export'))
  await click('new');await p.fill('#until','2099-12-19');await next()
  assert.match(await p.innerText('#notice'),/同意/)
  await click('view')
  assert(await p.isEnabled('#erase'))
  p.once('dialog',d=>d.accept());await click('erase')
  assert.equal(await p.inputValue('#until'),'')
  assert(await p.isDisabled('#erase'))
  await click('new')
 })
 let backup
 await t.test('一次完整初测的跳过、设备故障、内外材料隔离',async()=>{
  await fill('u01','Abcde123',true)
  await p.selectOption('#source',{index:3});assert(await p.isDisabled('#need'));assert(await p.isDisabled('#story'))
  await task([1,0,3,4])
  assert.equal(await p.innerText('#counter'),'1')
  assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
  await shot('results')
  const summary=await download('report')
  assert.match(summary,/只保存号码 \| 0 \/ 1/);assert.match(summary,/区分相邻号码 \| 1 \/ 1/)
  assert.match(summary,/理解不完整号码 \| 无尝试 \| 0 \| 0 \| 1 \| 0/)
  assert.match(summary,/结束这次等候 \| 无尝试 \| 0 \| 0 \| 0 \| 1/)
  assert.doesNotMatch(summary,/笔记|U01|2099-/)
  assert.equal(await p.locator('.entry b').count(),0)
  assert.match(await p.innerText('#summary'),/abcde123/)
  backup=JSON.parse(await download('export'));assert.equal(backup.rows[0].code,'U01')
 })
 await t.test('重复编号及同版本复测均拒绝',async()=>{
  await click('another');await fill('U01','bb123fde',true)
  assert.match(await p.innerText('#notice'),/代号已用/)
  await click('view')
  p.once('dialog',d=>d.accept())
  await p.click('[data-retest]')
  await fill('U01','abcde123',true,true);assert.match(await p.innerText('#notice'),/不同版本/)
  await p.fill('#build','bb123fde');await next()
  await task([0,2,0,0])
  const summary=await download('report')
  assert.match(summary,/共 1 人/);assert.match(summary,/可配对 1 人/)
  assert.match(summary,/只保存号码 \| 1 \| 1 \| 0 \| 0 \| 0/)
  assert.match(summary,/区分相邻号码 \| 1 \| 0 \| 1 \| 0 \| 0/)
  assert.match(summary,/理解不完整号码 \| 0 \| 0 \| 0 \| 0 \| 0/)
  assert.equal(await p.locator('[data-retest]').count(),0)
  assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
 })
 await t.test('隐私选择和空白处理',async()=>{
  await click('another');await fill('U02','c132bbee',false);await task([0,0,0,0])
  const s=await download('report');assert.doesNotMatch(s,/c132bbee/);assert.match(s,/共 1 人/)
  const data=JSON.parse(await download('export'))
  assert.equal(data.rows.length,3);assert.equal(data.rows.at(-1).publish,false)
  p.once('dialog',d=>d.accept());await p.locator('[data-delete]').first().click()
  assert.equal(await p.innerText('#counter'),'1');assert(await p.isDisabled('#report'))
  p.once('dialog',d=>d.accept());await click('erase');assert.equal(await p.innerText('#counter'),'0')
  await importJson(data)
  await p.waitForFunction(()=>document.querySelector('#counter').textContent==='3')
  assert.equal(await download('report'),s)
 })
 await t.test('损坏备份、重复、过期、字段变更、未同意均不替换当前页',async()=>{
  for(const update of [{consent:false},{until:'2020-02-28'},{raw:'no'},{task2:''},{story:'000000000'},{build:'zzzzzzzz'},{revision:'orphan'}]){
   await p.evaluate(()=>document.getElementById('notice').hidden=true)
   await importJson({...backup,rows:[{...backup.rows[0],...update}]})
   await p.waitForSelector('#notice:visible')
   assert.equal(await p.innerText('#counter'),'3')
  }
  p.once('dialog',d=>d.dismiss());await importJson(backup)
  await p.waitForTimeout(200)
  assert.equal(await p.innerText('#counter'),'3')
  assert.deepEqual(await p.evaluate(()=>[localStorage.length,sessionStorage.length]),[0,0])
  assert.deepEqual(remote,[]);assert.deepEqual(errors,[])
 })
 await t.test('中断退出、放弃草稿、跨删除日恢复和打印不泄露笔记',async()=>{
  await click('another')
  await fill('U09','e1ff23ab',true)
  p.once('dialog',d=>d.accept());await click('discard')
  assert.equal(await p.innerText('#counter'),'3')
  assert.equal(await p.inputValue('#code'),'')
  const mixed=JSON.parse(JSON.stringify(backup))
  mixed.rows.push({...backup.rows[0],code:'U12',until:'2000-01-01'})
  const handle=d=>d.accept()
  p.on('dialog',handle)
  await importJson(mixed)
  await p.waitForFunction(()=>document.querySelector('#counter').textContent==='1')
  p.off('dialog',handle)
  assert.doesNotMatch(await download('export'),/U12/)
  await p.evaluate(()=>{window.print=()=>{};document.getElementById('print').click()})
  await p.emulateMedia({media:'print'})
  assert.equal(await p.isVisible('#rows'),false)
  assert.equal(await p.isVisible('#summary'),true)
  assert.doesNotMatch(await p.innerText('body'),/U01|构造的测试笔记|2099-/)
  assert.deepEqual(errors,[])
  await p.emulateMedia({media:'screen'})
  await p.evaluate(()=>window.dispatchEvent(new Event('afterprint')))
 })
 await t.test('先观察再评分，误触、误判与提示后完成分开统计',async()=>{
  await click('another');await fill('U03','bb231fef',true)
  await p.selectOption('#source',{index:4});await next()
  assert.equal(await p.isVisible('#startReaction'),false)
  const set=(i,j)=>p.locator('input[name=task'+i+']').nth(j).check()
  await set(0,0);await set(1,1);await set(2,2);await set(3,3)
  await p.selectOption('#startReaction',{index:2})
  await p.selectOption('#partialReaction',{index:2})
  await next()
  assert.match(await p.innerText('#notice'),/冲突/)
  await set(0,1)
  await set(2,4)
  assert.equal(await p.isVisible('#partialReaction'),false)
  await set(2,2)
  assert.equal(await p.inputValue('#partialReaction'),'未观察')
  await p.selectOption('#partialReaction',{index:2})
  for(const width of [320,390,768,1280]){
   await p.setViewportSize({width,height:900})
   assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'task overflow '+width)
  }
  await shot('reactions');await next()
  await p.selectOption('#priority',{index:8});await p.check('#clean');await next()
  const report=await download('report')
  assert.match(report,/误点开启或进入授权　1 \/ 1 人/)
  assert.match(report,/直接认成 A38　1 \/ 1 人/)
  assert.match(report,/无可用观察。已尝试但未观察 1 人/)
  assert.doesNotMatch(report,/U03|U01|构造的测试/)
  const saved=JSON.parse(await download('export'))
  assert.equal(saved.rows.at(-1).partialReaction,'直接认成 A38')
  const event=saved.rows.at(-1)
  const pair={version:saved.version,rows:[
   event,{...event,build:'dd1234ef',revision:'修改文字',startReaction:'未误点',partialReaction:'未观察'},
   {...event,code:'U05',startReaction:'未误点'},{...event,code:'U05',build:'dd1234ef',revision:'修改文字'},
   {...event,code:'U08'},{...event,code:'U08',build:'dd1234ef',revision:'修改文字',publish:false}]}
  p.once('dialog',d=>d.accept());await importJson(pair)
  await p.waitForFunction(()=>document.getElementById('counter').textContent==='6')
  const comparison=await download('report')
  assert.match(comparison,/误点开启或进入授权　可比较 2 人。其中仅初测出现 1 人，仅复测出现 1 人/)
  assert.match(comparison,/直接认成 A38　可比较 1 人。其中仅初测出现 0 人，仅复测出现 0 人，两轮都出现 1 人/)
  assert.doesNotMatch(comparison,/U08|修改文字|U03/)
  const old=structuredClone(backup)
  old.version='echoguard-usability-1'
  delete old.rows[0].startReaction;delete old.rows[0].partialReaction
  p.once('dialog',d=>d.accept());await importJson(old)
  await p.waitForFunction(()=>document.getElementById('counter').textContent==='1')
  assert.match(await download('report'),/误点开启或进入授权　无可用观察/)
  assert.equal(JSON.parse(await download('export')).rows[0].startReaction,'未观察')
 })
 await t.test('初测与复测没有共同尝试时，可配对人数为零，逐项遍历所有结果组合',async()=>{
  const categories=['独立完成','提示后完成','尝试未成','跳过','设备异常']
  const pair=(code,pre,post)=>{
   const row=(v,again)=>({
    ...backup.rows[0],code,build:again?'cc2211ff':'cc2211aa',revision:again?'修改示例':'',
    task0:categories[v[0]],task1:categories[v[1]],task2:categories[v[2]],task3:categories[v[3]]})
   return [row(pre,false),row(post,true)]
  }
  const replace=async rows=>{
   p.once('dialog',d=>d.accept())
   await importJson({version:backup.version,rows})
   await p.waitForFunction(n=>document.getElementById('counter').textContent===String(n),rows.length)
   return download('report')
  }
  const none=await replace(pair('U50',[0,3,3,3],[3,0,4,3]))
  assert.match(none,/两轮均同意公开计数的有 1 人，至少一项任务可配对 0 人/)
  assert.doesNotMatch(none,/同人前后变化/)
  // For each of the four tasks, hold the other three skipped and try all 25 state pairs.
  const rows=[]
  for(let k=0;k<4;k++)for(let x=0;x<5;x++)for(let y=0;y<5;y++){
   const a=[3,3,3,3],b=a.slice()
   a[k]=x;b[k]=y
   rows.push(...pair('U'+String(rows.length/2).padStart(2,'0'),a,b))
  }
  const report=await replace(rows)
  assert.match(report,/两轮均同意公开计数的有 100 人，至少一项任务可配对 36 人/)
  assert.equal(report.split('| 9 | 2 | 2 | 1 | 4 |').length-1,4)
  assert.deepEqual(errors,[])
 })
 await t.test('跨过复测的删除日，同人两轮一起移除，不阻断其他人保存',async()=>{
  await p.clock.setFixedTime(new Date(2030,2,1,11))
  const earlier={...backup.rows[0],until:'2030-03-09'}
  const mixed={version:backup.version,rows:[earlier,
    {...earlier,revision:'复测',build:'abcabcab',until:'2030-03-02'},
    {...earlier,code:'U02',build:'de234f56'}]}
  p.once('dialog',d=>d.accept());await importJson(mixed)
  await p.waitForFunction(()=>document.getElementById('counter').textContent==='3')
  await click('another');await fill('U03','bbaa76fe',true)
  await p.clock.setFixedTime(new Date(2030,2,2,0,0,1))
  await p.evaluate(()=>window.dispatchEvent(new Event('focus')))
  assert.equal(await p.innerText('#counter'),'1')
  assert.equal(await p.inputValue('#code'),'U03')
  await task([1,0,2,3])
  const report=await download('report')
  assert.match(report,/共 2 人/)
  assert.doesNotMatch(report,/abcabcab|abcde123/)
  assert.deepEqual(JSON.parse(await download('export')).rows.map(x=>x.code),['U02','U03'])
  await p.locator('[data-retest]').first().click()
  await fill('U02','bcdef654',true,true)
  await p.fill('#story','应被清除的到期草稿')
  await p.clock.setFixedTime(new Date(2030,2,9,1))
  await next()
  assert.equal(await p.innerText('#counter'),'1')
  assert.equal(await p.inputValue('#story'),'')
  assert.equal(await p.inputValue('#code'),'')
  assert.equal(await p.isVisible('#expiry'),true)
  await click('view')
  assert.deepEqual(JSON.parse(await download('export')).rows.map(x=>x.code),['U03'])
  assert.deepEqual(errors,[]);assert.deepEqual(remote,[])
 })
 await t.test('撤回正在复测的参与者时也清除隐藏的代号和草稿',async()=>{
  await p.click('[data-retest]')
  await fill('U03','defffabc',true,true)
  await p.fill('#story','待撤回的虚构内容')
  await click('view')
  p.once('dialog',d=>d.accept());await p.click('[data-delete]')
  assert.equal(await p.innerText('#counter'),'0')
  assert.equal(await p.inputValue('#code'),'')
  assert.equal(await p.inputValue('#story'),'')
  assert.doesNotMatch(await p.textContent('body'),/U03|待撤回的虚构内容/)
  assert.equal(await p.innerText('#new'),'访谈与试用')
  assert(await p.isDisabled('#erase'))
  assert(await p.isDisabled('#report'))
  assert.deepEqual(errors,[]);assert.deepEqual(remote,[])
 })
 }finally{await b.close()}
})
