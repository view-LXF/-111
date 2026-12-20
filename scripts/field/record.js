const META=DATA.meta,N=META.length,key='eg-rec-'+DATA.version
let index=0,rows=META.map(()=>['','','','','']),local=true
let snapshot=null,conflict=false
const done=r=>!!r[0]&&!!r[2]
const state=r=>done(r)?'done':r.some(Boolean)?'partial':''
const prior=()=>{
  try{
    snapshot=localStorage.getItem(key)
    if(snapshot!==null){
      const data=JSON.parse(snapshot)
      rows=verify(data.table,false)
      index=Number.isInteger(data.index)&&data.index>=0&&data.index<N?data.index:0
    }
  }catch(e){local=false}
}
prior()
el('tag').textContent='记录员用表 · '+N+' 组'
tools.innerHTML='<button id="load">导入进度</button><button id="export">备份 CSV</button><button id="share" class="primary">导出去备注 CSV</button>'
main.innerHTML='<div class="line"><div class="hero"><h1>现场记录</h1><p>每组只监听一个号。按指定顺序播放两次同一段录音。</p></div>'+
  '<div class="progress"><div class="line"><b id="count"></b><small id="save"></small></div><progress aria-label="已完成组数" id="progress" max="'+N+'" value="0"></progress></div></div>'+
  '<div id="warning" class="note alert" role="alert" hidden></div>'+
  '<div class="workspace"><section class="recordpane"><div class="ticket"><div aria-live="polite"><div class="eyebrow" id="sceneinfo"></div><h2 id="code"></h2><small id="seq"></small></div>'+
  '<div class="target"><span class="eyebrow">监听目标</span><strong id="keyword"></strong></div></div>'+
  '<div class="inside"><div class="line"><h3 id="order"></h3><button id="gap">间隔计时 15 秒</button></div>'+
  '<div class="passes" id="passes"></div><label>备注（选填）<textarea id="memo" maxlength="240" rows="2" placeholder="距离、音量、重复提示或重测原因"></textarea></label>'+
  '<div class="actions"><button id="prev">上一组</button><button id="clear" class="plain">清空本组</button><button class="primary" id="next">下一组</button></div></div></section>'+
  '<aside class="side"><h2>定位试次</h2><label>场景<select id="scene">'+options(DATA.scenes)+'</select></label>'+
  '<label>说话人<select id="person">'+options(speakers)+'</select></label><div id="grid" class="grid" aria-label="当前场景与说话人的试次"></div>'+
  '<div class="legend"><span><b></b>已完成</span><span><b class="incomplete"></b>未填完</span></div><button id="missing">下一组未完成</button><hr class="divider">'+
  '<div class="note"><b>只改变「严格核对排号」</b><br>A 关闭，B 开启。两轮均关闭字母复核，保持其他设置一致。<br><br>停麦前看本轮目标的「提醒」卡。出现过「已听到」选自动，仅「请核对」选核对，完整观察后未提示选无。环境警报不计。</div></aside></div>'+
  '<details><summary>测试准备、键盘操作与数据保存</summary><p>先征得录音同意。用同一手机、同一任务、同一音量和距离。按资源包中编号取录音，每轮开启持续守护，等待模型就绪。先留 2 秒安静再播放，播完至少等 12 秒，停止监听再切换规则。两轮至少间隔 15 秒，可使用间隔计时。不要根据识别结果选择性重测。</p>'+
  '<p>可按 1、2、3 依次记录首轮的自动、核对、无。按 7、8、9 记录次轮。左右方向键切换组。延时指从录音中开始说话到首次可见提示，经同一时间基准测得的毫秒数。没有可靠测量就留空。空白结果会阻止评分。</p>'+
  '<p>进度仅尝试保存在当前浏览器。文件换位置、使用无痕窗口或删除缓存都可能使记录丢失。「备份 CSV」和「导出完整记录」含备注，限内部保管。获准交接时用「导出去备注 CSV」，此副本仍含说话人编号。换设备后可用导入进度继续。</p><button id="erase" class="danger">清除本地记录</button></details>'
function storageStatus(){
  el('save').textContent=local?'保存在本机':'请导出备份'
  el('save').style.color=local?'':'#91420a'
  const warning=el('warning')
  warning.hidden=local
  if(local)return
  warning.textContent=conflict?
    '另一页已更改本机记录。本页暂停保存，请导出本页 CSV，核对两份记录后只用一个页面继续。':
    '本机存储不可用或旧记录格式有误。本页更改只在当前窗口保留，请及时导出 CSV。'
  toast(warning.textContent)
}
function unchanged(){
  const current=localStorage.getItem(key)
  if(current===snapshot)return true
  // Other tabs may navigate without changing the recorded table.
  if(current&&snapshot&&JSON.stringify(JSON.parse(current).table)===JSON.stringify(JSON.parse(snapshot).table)){
    snapshot=current
    return true
  }
  conflict=true
  return false
}
function unsaved(e){
  e.preventDefault()
  e.returnValue=true
}
function save(edited=true){
  // A delayed CSV read must not undo later edits, even when the last result was cleared.
  if(edited)cancelImport()
  if(local){
    try {
      if(!unchanged())local=false
      else{
        const value=JSON.stringify({table:tableFor(rows),index})
        if(value!==snapshot)localStorage.setItem(key,value)
        snapshot=value
      }
    }catch(e){local=false}
    if(!local)storageStatus()
  }
  if(!local&&edited)window.addEventListener('beforeunload',unsaved)
}
window.addEventListener('storage',e=>{
  if(!local||(e.key!==null&&e.key!==key))return
  try{local=unchanged()}catch(e){local=false}
  if(!local)storageStatus()
})
function stats(){
  const n=rows.filter(done).length
  el('count').textContent='已完成 '+n+' / '+N+' 组'
  el('progress').value=n
  el('missing').disabled=n===N
  el('clear').disabled=!state(rows[index])
  el('prev').disabled=index===0
  el('next').textContent=index<N-1?'下一组':n===N?'导出完整记录':'查找未完成项'
  el('grid').querySelectorAll('button').forEach(b=>{
    const k=+b.dataset.i
    b.className=state(rows[k])
    b.setAttribute('aria-current',String(index===k))
    b.setAttribute('aria-label',META[k][0]+' '+(done(rows[k])?'已完成':state(rows[k])?'未填完':'空白'))
  })
}
function jump(i,showTarget=true,edited=false) {
  if(i<0||i>=N)return
  index=i
  const [code,scene,person,kw,order]=META[i],rec=rows[i]
  el('sceneinfo').textContent=scene+'　'+person
  el('code').textContent=code
  el('keyword').textContent=kw
  el('seq').textContent='第 '+(i+1)+' 组，共 '+N+' 组'
  el('order').textContent='先 '+order[0]+'，后 '+order[1]
  el('memo').value=rec[4]
  el('scene').value=DATA.scenes.indexOf(scene);el('person').value=speakers.indexOf(person)
  el('passes').replaceChildren()
  for(const block of order){
    const pass=document.createElement('div'),c=block==='A'?0:2
    pass.className='pass';pass.dataset.block=block
    pass.innerHTML='<h3><span class="letter">'+block+'</span>严格核对'+(block==='A'?'关闭':'开启')+'<small>第 '+(order.indexOf(block)+1)+' 轮</small></h3>'+
      '<div role="group" class="choices" aria-label="'+block+' 结果">'+DATA.outcomes.map(v=>'<button aria-pressed="'+(rec[c]===v)+'">'+v+'</button>').join('')+'</div>'+
      '<div class="measure"><label class="latency">延时 ms<input type="text" aria-label="'+block+' 延时毫秒" inputmode="numeric" placeholder="可留空"></label>'+
      '<button class="undo plain" aria-label="撤回 '+block+' 轮">撤回本轮</button></div>'
    const input=pass.querySelector('input'),buttons=[...pass.querySelectorAll('.choices button')],undo=pass.querySelector('.undo')
    undo.disabled=!rec[c]
    input.disabled=!rec[c]||rec[c]==='无';input.value=rec[c+1]
    input.oninput=()=>{
      if(!/^[0-9]{0,8}$/.test(input.value)){input.value=rec[c+1];toast('未保存这次输入。请填 1 至 8 位整数毫秒，或留空。');return}
      rec[c+1]=input.value;save()
    }
    undo.onclick=()=>{
      if(!confirm('撤回 '+code+' 的 '+block+' 轮结果和延时？另一轮和备注会保留。'))return
      rec[c]=rec[c+1]=''
      jump(i,false,true)
    }
    buttons.forEach(b=>b.onclick=()=>{
      if(b.textContent==='无'&&rec[c+1]&&!confirm(code+' 的 '+block+' 轮改为「无」将清除 '+rec[c+1]+' 毫秒的延时，确认修改？'))return
      rec[c]=b.textContent
      undo.disabled=false
      buttons.forEach(other=>other.setAttribute('aria-pressed',String(other===b)))
      input.disabled=rec[c]==='无'
      if(input.disabled)rec[c+1]=input.value=''
      stats();save()
    })
    el('passes').append(pass)
  }
  el('grid').replaceChildren()
  META.forEach(([code,s,p],k)=>{
    if(s!==scene||p!==person)return
    const b=document.createElement('button')
    b.textContent=code.slice(-2);b.dataset.i=k;b.onclick=()=>jump(k)
    el('grid').append(b)
  })
  stats();save(edited)
  if(showTarget)reveal(document.querySelector('.ticket'))
}
function chooseGroup(){
  const i=META.findIndex(([,s,p])=>s===DATA.scenes[+el('scene').value]&&p===speakers[+el('person').value])
  if(i>=0)jump(i,false)
}
function missing(){
  for(let step=1;step<=N;step++){
    const k=(index+step)%N
    if(!done(rows[k])){jump(k);return}
  }
}
function exportNow(omitNotes=false){
  const n=rows.filter(done).length
  const table=tableFor(omitNotes?rows.map(r=>[...r.slice(0,4),'']):rows)
  const label=(speakers.length===1?'字母-'+speakers[0]+'-':'')+(omitNotes?'去备注-':'')
  try{verify(table,false);download('听界记录-'+label+n+'组-'+Date.now()+'.csv',table)}
  catch(e){toast(e.message);return}
  if(omitNotes){
    toast('已去除备注。仍含试次和说话人编号，仅限获准的内部复核。原备注留在本页。')
    return
  }
  window.removeEventListener('beforeunload',unsaved)
  toast('备份含备注，请内部保管。'+(n===N?'交接评分请另选「导出去备注 CSV」。':'尚有 '+(N-n)+' 组未完成。'))
}
el('scene').onchange=el('person').onchange=chooseGroup
el('memo').oninput=()=>{rows[index][4]=el('memo').value;stats();save()}
el('load').onclick=()=>pick.click();el('export').onclick=()=>exportNow()
el('share').onclick=()=>exportNow(true)
el('prev').onclick=()=>jump(index-1)
el('next').onclick=()=>{if(index<N-1)jump(index+1);else if(rows.every(done))exportNow();else missing()}
el('clear').onclick=()=>{if(confirm('清空 '+META[index][0]+' 的两轮记录和备注？')){rows[index]=['','','','',''];jump(index,true,true)}}
el('missing').onclick=missing
el('erase').onclick=()=>{
  if(conflict){storageStatus();return}
  if(!confirm('此操作会清除本浏览器里当前套件的记录。确认已导出备份并清除？'))return
  try{
    if(!unchanged()){local=false;storageStatus();return}
    localStorage.removeItem(key)
    snapshot=null;local=true
  }catch(e){
    toast('无法清除本机记录，已保留本页内容。请先导出 CSV，再检查浏览器存储设置。')
    return
  }
  cancelImport()
  rows=META.map(()=>['','','','','']);index=0
  window.removeEventListener('beforeunload',unsaved)
  jump(0);storageStatus()
  if(local)toast('已清空当前套件的本机记录。')
}
el('gap').onclick=()=>{
  const b=el('gap'),until=Date.now()+15000
  b.disabled=true
  function tick(){
    const sec=Math.ceil((until-Date.now())/1000)
    if(sec<=0){b.disabled=false;b.textContent='再计时 15 秒';toast('间隔已满。核对规则开关和监听状态后再播放。')}
    else{b.textContent='还剩 '+sec+' 秒';setTimeout(tick,250)}
  }
  tick()
}
const cancelImport=fileHandler(false,data=>{
  if(rows.some(state)&&!confirm('用导入文件替换当前记录？未导出的进度将被覆盖。'))return
  rows=data
  window.removeEventListener('beforeunload',unsaved)
  jump(Math.max(0,rows.findIndex(r=>!done(r))))
  toast('导入成功，已检查编号、顺序和结果格式。')
})
document.addEventListener('keydown',e=>{
  if(!keyFree(e)||e.repeat)return
  if(e.key==='ArrowLeft'||e.key==='ArrowRight'){e.preventDefault();jump(index+(e.key==='ArrowRight'?1:-1));return}
  const p='123789'.indexOf(e.key)
  if(p>=0){e.preventDefault();el('passes').querySelectorAll('.choices button')[p].click()}
})
jump(index,false)
storageStatus()
