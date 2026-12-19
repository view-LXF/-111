const groups=DATA.scenes,lines=DATA.lines
let index=0
tools.innerHTML='<button id="print" class="primary">打印本组播报稿</button>'
main.innerHTML='<div class="hero"><h1>播报稿</h1><p>请按自己的日常语速读完整句话，保留自然口音。不要念编号。停顿后再录下一句。</p></div>'+
  '<div class="line"><div class="tools"><label>场景<select id="scene">'+options(groups)+'</select></label>'+
  '<label>说话人<select id="person">'+options(speakers)+'</select></label></div><h3 id="group"></h3></div>'+
  '<section class="speaker" aria-live="polite"><div id="id" class="eyebrow"></div><div id="spoken"></div></section>'+
  '<div class="actions"><button id="prev">上一句</button><span id="serial"></span><button id="next" class="primary">下一句</button></div>'+
  '<div class="listread" id="list"></div><div class="note no-print" style="margin-top:20px">取得同意后，由主持人另行录音并按编号命名。本页只提供朗读文本。</div>'
function redraw(k,showScript=true){
  index=k
  const [id,s,p,text]=lines[index]
  el('scene').value=groups.indexOf(s);el('person').value=speakers.indexOf(p)
  el('id').textContent=id;el('spoken').textContent=text;el('group').textContent=s+'　'+p
  const subset=lines.map((r,j)=>r[1]===s&&r[2]===p?j:-1).filter(j=>j>=0)
  el('serial').textContent=(subset.indexOf(k)+1)+' / '+subset.length
  el('prev').disabled=k===subset[0];el('next').disabled=k===subset.at(-1)
  el('list').replaceChildren()
  for(const j of subset){
    const b=document.createElement('button'),small=document.createElement('small')
    if(j===k){b.className='current';b.setAttribute('aria-current','true')}
    small.textContent=lines[j][0]
    b.append(small,lines[j][3]);b.onclick=()=>redraw(j);el('list').append(b)
  }
  if(showScript)reveal(document.querySelector('.speaker'))
}
el('prev').onclick=()=>redraw(index-1)
el('next').onclick=()=>redraw(index+1)
el('person').onchange=el('scene').onchange=()=>{
  const s=groups[+el('scene').value],p=speakers[+el('person').value]
  redraw(lines.findIndex(r=>r[1]===s&&r[2]===p))
}
el('print').onclick=()=>print()
document.addEventListener('keydown',e=>{
  if(!keyFree(e)||e.repeat)return
  if(e.key==='ArrowRight')el('next').click()
  if(e.key==='ArrowLeft')el('prev').click()
})
redraw(0,false)
