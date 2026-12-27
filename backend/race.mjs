import {randomUUID} from 'node:crypto'
import assert from 'node:assert/strict'
const base='http://127.0.0.1:18761/api/'
async function create(){
 const reg=await fetch(base+'register',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({name:'race_'+randomUUID().slice(0,8),password:randomUUID()})})
 assert.ok(reg.ok,'Test user registration failed or rate limited')
 const Cookie=reg.headers.get('set-cookie').split(';')[0]
 return async(path,body)=>{
  const r=await fetch(base+path,{method:body?'POST':'GET',headers:{Cookie,'Content-Type':'application/json'},body:body?JSON.stringify(body):undefined})
  const data=await r.json()
  if(!r.ok&&path!=='confirm')throw new Error(data.error)
  return data
 }
}
const users=await Promise.all(Array.from({length:12},create))
const day=(await users[0]('state')).days.at(-1)
const pick={day,h:20,c:2}
const cards=await Promise.all(users.map(user=>user('prepare',pick)))
assert.ok(cards.every(c=>c.action==='BOOK'),'Choose another empty test slot')
const t=performance.now()
const results=await Promise.all(users.map((user,i)=>user('confirm',cards[i])))
console.log('12 distinct accounts, parallel submit:',Math.round(performance.now()-t),'ms total')
assert.equal(results.filter(x=>x.action==='BOOK').length,1)
console.log(results.filter(x=>x.error).map(x=>x.error))
assert.equal(results.filter(x=>x.error==='场次状态已改变，请重新选择').length,11)
const rows=(await Promise.all(users.map(x=>x('state')))).flatMap(x=>x.mine)
assert.equal(rows.length,1)
const winner=users[results.findIndex(x=>x.id)]
await winner('confirm',await winner('prepare',rows[0]))
const single=users[0]
const conflict=await Promise.all([0,1].map(c=>single('prepare',{...pick,c})))
const res=await Promise.all(conflict.map(c=>single('confirm',c)))
assert.equal(res.filter(x=>x.id).length,1)
const act=(await single('state')).mine.filter(x=>x.status==='BOOK')
assert.equal(act.length,1)
await single('confirm',await single('prepare',act[0]))
console.log('PASS: 1 winner, 11 stale intents rejected. Concurrent same-user conflict also passed.')
