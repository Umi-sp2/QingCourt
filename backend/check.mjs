import assert from 'node:assert/strict'
import {randomUUID} from 'node:crypto'
const base='http://127.0.0.1:18761/api/'
async function client(){
 let cookie=''
 async function call(path,b,allow=false){
 const r=await fetch(base+path,{method:b?'POST':'GET',headers:{Cookie:cookie,'Content-Type':'application/json'},body:b?JSON.stringify(b):undefined})
 cookie=r.headers.get('set-cookie')?.split(';')[0]||cookie
 const raw=await r.text()
 if(!r.ok&&!allow)throw Error(path+': '+r.status+' '+raw.slice(0,160))
 if(!r.ok)return {error:r.status}
 if(path==='chat')return JSON.parse(raw.trim().split('\n').filter(x=>x.startsWith('data:')).at(-1).slice(5))
 return JSON.parse(raw)
 }
 await call('register',{name:'qa_'+randomUUID().slice(0,8),password:randomUUID()})
 return call
}
const a=await client(), b=await client(), c=await client()
const state=await a('state'),day=state.days[6],slot={day,h:21,c:3}
assert.ok(!state.busy.find(x=>x[0]===day&&x[1]===3&&x[2]===21),'test slot in use')
const card=await a('prepare',slot)
assert.ok((await b('confirm',card,true)).error)
const results=await Promise.all(Array.from({length:100},()=>a('confirm',card)))
assert.equal(new Set(results.map(x=>x.id)).size,1)
assert.equal((await a('state')).mine.length,1)
assert.ok((await a('prepare',{...slot,c:2},true)).error)
for(const user of [b,c]){const wait=await user('prepare',slot);assert.equal(wait.action,'WAIT');await user('confirm',wait)}
for(const user of [a,b,c]){
 const row=(await user('state')).mine[0];assert.equal(row.status,'BOOK')
 const cancel=await user('prepare',row)
 await Promise.all(Array.from({length:10},()=>user('confirm',cancel)))
}
const again=await a('prepare',slot)
assert.equal(again.action,'BOOK')
const booked=await a('confirm',again)
await a('confirm',await a('prepare',{...slot,id:booked.id}))
console.log('PASS: 100 concurrent confirmations, ownership, conflicts, queue, retry, rebook')
for(const q of ['明天网球场有空吗','如何候补？','预约明天网球场 15:00','查我的预约']){
 const start=Date.now(),ans=await a('chat',{q})
 console.log(q,ans.text,ans.source,ans.card?.action,Date.now()-start)
 if(q.startsWith('预约'))assert.equal(ans.card?.h,15)
}
assert.equal((await a('history')).length,4)
console.log('PASS: SSE, history, assistant confirmation')
