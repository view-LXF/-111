el('tag').textContent='主持人保管，试验结束后使用'
main.innerHTML='<div class="hero"><div class="eyebrow">主持人用表</div><h1>配对评分</h1><p>导入现场记录员导出的完整 CSV，按同一条录音比较 A 和 B。A 关闭严格核对，B 开启严格核对。两轮都关闭字母复核。</p></div>'+
  '<div class="panel importer"><h2>校验 '+DATA.meta.length+' 组记录</h2><p>自动核对编号、说话人、场景、目标号和顺序。任一轮未填完都不会计分。导入文件只在本地处理，关闭页面后清除评分。</p>'+
  '<button class="primary" id="open">选择现场记录 CSV</button><small id="source" role="status">等待导入</small></div>'+
  '<div id="results" hidden><div class="metrics" id="cards"></div><section><div class="panel-title"><h2>配对结果</h2><span class="kicker" id="n"></span></div>'+
  '<div id="summary"></div><p>有提示包括自动和人工核对。误自动与误核对分别列出，正例覆盖不等同于自动命中。</p></section>'+
  '<section><h2>具体哪些录音变了</h2><div id="changes"></div><div class="note" style="margin-top:16px">比较同一条录音的两次播放。仅有 A 或仅有 B 的编号可直接用于复查。设备、位置与音量的改变都可能影响结果。</div></section>'+
  '<section><h2>首次提示延时</h2><div id="time"></div><p>仅统计正例且发出提示的试次。时间从录音中开始说话到首次可见提示，单位为毫秒。空值不当作零。两组有可用延时的录音可能不同，不能直接把差值解释为提速。</p></section>'+
  '<section><h2>按说话人查看</h2><div id="speaker"></div><p>本表含 '+speakers.length+' 个说话人编号，每个编号对应多条录音。结论限于本次受控回放，无法推断人群表现或每小时误报。</p></section></div>'
function count(rs,fn){return rs.filter(fn).length}
function percent(n,d){return (n*100/d).toFixed(1)+'%'}
function median(v){return (v[Math.floor(v.length/2)]+v[Math.floor((v.length-1)/2)])/2}
function table(headers,rows){
  return '<div class="table"><table><thead><tr>'+headers.map(h=>'<th scope="col">'+h+'</th>').join('')+
    '</tr></thead><tbody>'+rows.map(r=>'<tr>'+r.map(n=>'<td>'+n+'</td>').join('')+'</tr>').join('')+'</tbody></table></div>'
}
function describe(rows,j){
  const pos=rows.filter(r=>r.pos),neg=rows.filter(r=>!r.pos)
  const a=count(pos,r=>r.rec[j]==='自动'),b=count(pos,r=>r.rec[j]==='核对')
  const fa=count(neg,r=>r.rec[j]==='自动'),fb=count(neg,r=>r.rec[j]==='核对')
  const times=pos.filter(r=>r.rec[j+1]).map(r=>Number(r.rec[j+1])).sort((a,b)=>a-b)
  return {n:pos.length,m:neg.length,a,b,fa,fb,hits:a+b,errors:fa+fb,times}
}
function card(title,value,detail){
  return '<div class="metric"><b>'+title+'</b><strong>'+value+'</strong><small>'+detail+'</small></div>'
}
function show(data,filename){
  const rows=data.map((rec,i)=>({pos:DATA.labels[i]==='正',id:DATA.meta[i][0],scene:DATA.meta[i][1],speaker:DATA.meta[i][2],rec}))
  const a=describe(rows,0),b=describe(rows,2)
  el('source').textContent='已通过校验　'+filename
  el('cards').innerHTML=card('B 有提示',b.hits+' / '+b.n,'A 有提示 '+a.hits+' / '+a.n)+
    card('B 误提醒',b.errors+' / '+b.m,'A 误提醒 '+a.errors+' / '+a.m)+
    card('B 自动命中',b.a+' / '+b.n,'A 自动命中 '+a.a+' / '+a.n)+
    card('B 误自动',b.fa+' / '+b.m,'A 误自动 '+a.fa+' / '+a.m)
  const headers=['范围','规则','正例','自动','核对','漏检','覆盖','干扰','误自动','误核对','安静']
  const time=[['范围','规则','有延时 / 有提示','中位数 ms','P95 ms']]
  const overview=[headers],detail=[headers]
  const prefixes=DATA.letters?[...'AHDB'].map(c=>[c+' 开头',rows.filter((r,i)=>DATA.meta[i][3].startsWith(c))]):[]
  for(const [label,items] of [['全部',rows],...DATA.scenes.map(s=>[s,rows.filter(r=>r.scene===s)]),...prefixes,...speakers.map(s=>[s,rows.filter(r=>r.speaker===s)])]){
    for(const [rule,j] of [['A',0],['B',2]]){
      const {n,m,a,b,fa,fb,hits,times}=describe(items,j)
      const perPerson=speakers.includes(label)
      const target=perPerson?detail:overview
      target.push([label,rule,n,a,b,n-hits,percent(hits,n),m,fa,fb,m-fa-fb])
      if(!perPerson)time.push([label,rule,times.length+' / '+hits,times.length?median(times):'—',times.length?times[Math.ceil(times.length*.95)-1]:'—'])
    }
  }
  el('n').textContent=(DATA.letters?'字母短表 · '+DATA.letters+' · ':'')+rows.length+' 条录音，'+rows.length*2+' 次回放'
  for(const [id,arr] of [['summary',overview],['speaker',detail],['time',time]])el(id).innerHTML=table(arr[0],arr.slice(1))
  const list=[
    ['B 补回的真叫号',r=>r.pos&&r.rec[0]==='无'&&r.rec[2]!=='无'],
    ['B 新增的漏检',r=>r.pos&&r.rec[0]!=='无'&&r.rec[2]==='无'],
    ['B 消除的误提醒',r=>!r.pos&&r.rec[0]!=='无'&&r.rec[2]==='无'],
    ['B 新增的误提醒',r=>!r.pos&&r.rec[0]==='无'&&r.rec[2]!=='无'],
    ['自动和核对之间的变化',r=>r.rec[0]!==r.rec[2]&&r.rec[0]!=='无'&&r.rec[2]!=='无'],
    ['两组都漏掉的叫号',r=>r.pos&&r.rec[0]==='无'&&r.rec[2]==='无'],
    ['两组都有误提醒的干扰',r=>!r.pos&&r.rec[0]!=='无'&&r.rec[2]!=='无']
  ]
  el('changes').innerHTML=list.map(([label,f])=>{
    const selected=rows.filter(f).map(r=>r.id+'（'+r.rec[0]+' → '+r.rec[2]+'）')
    return '<details><summary>'+label+'　'+selected.length+' 条</summary><p>'+(selected.join('、')||'没有符合条件的录音')+'</p></details>'
  }).join('')
  tools.innerHTML='<button id="print">打印结果</button><button class="primary" id="out">导出汇总</button>'
  el('print').onclick=()=>print()
  el('out').onclick=()=>download(DATA.letters?'听界配对评分-字母-'+DATA.letters+'.csv':'听界配对评分.csv',[
    ...overview,...detail.slice(1),[],...time,[],
    ['编号','场景','说话人','正负','A','B','A 延时毫秒','B 延时毫秒'],
    ...rows.map(r=>[r.id,r.scene,r.speaker,r.pos?'正':'负',r.rec[0],r.rec[2],r.rec[1],r.rec[3]])])
  el('results').hidden=false
}
el('open').onclick=()=>pick.click()
pick.addEventListener('change',()=>{
  if(!pick.files.length)return
  el('results').hidden=true
  el('source').className=''
  el('source').textContent='正在检查现场记录…'
  tools.replaceChildren()
})
fileHandler(true,show,message=>{
  el('source').className='note alert'
  el('source').textContent='未评分。'+message
})
