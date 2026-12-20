const el=id=>document.getElementById(id)
const main=el("main"),tools=el("tools"),pick=el('pick')
const pad=n=>String(n).padStart(2,'0')
const options=items=>items.map((s,i)=>'<option value="'+i+'">'+s+'</option>').join('')
const speakers=[...new Set((DATA.meta ?? DATA.lines).map(r=>r[2]))]
let toastId
function toast(msg) {
  clearTimeout(toastId)
  el('toast').textContent=msg
  el('toast').hidden=false
  toastId=setTimeout(()=>el('toast').hidden=true,5700)
}
function check(ok,msg){if(!ok)throw new Error(msg)}
function reveal(panel){
  const box=panel.getBoundingClientRect()
  if(box.top<0||box.bottom>innerHeight)panel.scrollIntoView({block:'start'})
}
function parse(text) {
  const rows=[],row=[]
  let field='',quoted=false,closed=false
  const end=()=>{row.push(field);field='';closed=false}
  text=text.replace(/^\uFEFF/,'').replace(/\r\n?/g,'\n')
  for(let i=0;i<text.length;i++) {
    const ch=text[i]
    if(ch==='"'&&quoted) {
      if(text[i+1]==='"'){field+='"';i++}
      else{quoted=false;closed=true}
    }else if(quoted)field+=ch
    else if(ch==='"'){check(!field&&!closed,'引号格式错误');quoted=true}
    else if(ch===',')end()
    else if(ch==='\n'){end();rows.push(row.splice(0))}
    else{check(!closed,'引号后有多余字符');field+=ch}
  }
  check(!quoted,'有未闭合的引号')
  if(field||closed||row.length){end();rows.push(row)}
  return rows
}
function verify(table,complete,fromCsv=false) {
  const same=(a,b)=>a.length===b.length&&a.every((s,j)=>s===b[j])
  check(Array.isArray(table)&&table.every(r=>Array.isArray(r)&&r.every(s=>typeof s==='string')),'记录中有无法读取的字段。')
  check(table.length&&same(table[0],DATA.columns),'表头有改动。请选择本套件的 UTF-8 现场记录 CSV。')
  check(table.length===DATA.meta.length+1,'需要完整的 '+DATA.meta.length+' 行表格，未完成的试次保留空白行。')
  const byId=new Map(DATA.meta.map((m,i)=>[m[0],i])),seen=new Set(),out=[]
  for(const row of table.slice(1)) {
    const code=row[0],i=byId.get(code)
    check(i!==undefined&&row.length===DATA.columns.length,'遇到未知编号或列数有误。')
    check(!seen.has(code),code+' 重复出现。')
    check(same(row.slice(0,5),DATA.meta[i]),code+' 的场景、说话人、目标或顺序有变化。')
    for(const j of [5,7]){
      check(DATA.outcomes.includes(row[j])||(!complete&&!row[j]),code+' 的 '+(j===5?'A':'B')+' 结果为空或有误。')
      check(!row[j+1]||(['自动','核对'].includes(row[j])&&/^[0-9]{1,8}$/.test(row[j+1])),code+' 的延时应为不超过八位的非负整数毫秒，未提示时请留空。')
    }
    const rec=row.slice(5)
    // Only the spreadsheet export adds a protective apostrophe. Cache text is raw.
    if(fromCsv&&/^'+\s*[=+\-@＝＋－＠]/u.test(rec[4]))rec[4]=rec[4].slice(1)
    check(rec[4].length<=240,code+' 的备注超过 240 字。')
    seen.add(code)
    out[i]=rec
  }
  return out
}
function tableFor(data) { return [DATA.columns,...data.map((rec,i)=>DATA.meta[i].concat(rec))] }
function writeCsv(rows){
  return '\uFEFF'+rows.map(row=>row.map(s=>{
    let text=String(s)
    if(/^'*\s*[=+\-@＝＋－＠]/u.test(text))text="'"+text
    return '"'+text.replaceAll('"','""')+'"'
  }).join(',')).join('\r\n')+'\r\n'
}
function download(name,rows){
  const a=document.createElement('a'),url=URL.createObjectURL(new Blob([writeCsv(rows)],{type:'text/csv;charset=utf-8'}))
  a.href=url;a.download=name;document.body.append(a);a.click();a.remove()
  setTimeout(()=>URL.revokeObjectURL(url),10000)
}
function fileHandler(complete,accept,onError) {
  let latest=0
  pick.onchange=async()=>{
    const file=pick.files[0]
    pick.value=''
    if(!file)return
    const request=++latest
    el('toast').hidden=true
    try {
      check(file.size<1024*1024,'文件超过 1 MB，请选择现场记录 CSV。')
      const buffer=await file.arrayBuffer()
      if(request!==latest)return
      const text=new TextDecoder('utf-8',{fatal:true}).decode(buffer)
      const data=verify(parse(text),complete,true)
      accept(data,file.name)
    }catch(e){
      if(request!==latest)return
      const message=e instanceof TypeError?'请用 UTF-8 编码保存 CSV。':e.message
      if(onError)onError(message)
      toast(message)
    }
  }
  return ()=>{latest++}
}
function keyFree(e){
  return !e.ctrlKey&&!e.metaKey&&!e.altKey&&!e.isComposing&&!e.target.closest('textarea,input,select,[contenteditable]')
}
