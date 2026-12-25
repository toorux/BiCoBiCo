// Offline exercise of the actual inline script. No WebView, real challenge or network.
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {runInNewContext} from 'node:vm'

const src = readFileSync(new URL('../app/src/main/java/ink/tooru/bicobico/platform/VerifyActivity.kt',import.meta.url),'utf8')
const script = src.match(/<script>([\s\S]*?)<\/script>/)[1].replaceAll('$timestamp','42')
const data = {geetest_challenge:'sample',geetest_validate:'sample',geetest_seccode:'sample'}
for (const configFirst of [true,false]) {
  for (const order of ['success-close','close-with-result','cancel','error','missing','load-error']) {
    const messages = [], scripts = [], handlers = {}, button = {}
    let listener, starts = 0
    const widget = {
      onSuccess(f){ handlers.success=f;return this },
      onClose(f){ handlers.close=f;return this },
      onError(f){ handlers.error=f;return this },
      onReady(f){ f() },
      verify(){ starts++ },
      getValidate(){ return ['cancel','missing'].includes(order) ? null : data }
    }
    const window = {
      addEventListener(name,fn){listener=fn},
      removeEventListener(){listener=null}
    }
    const document = {
      getElementById(){return button},
      createElement(){return {}},
      head:{appendChild(script){scripts.push(script)}}
    }
    runInNewContext(script,{window,document,Geetest(config){assert.equal(config.product,'bind');return widget}})
    listener({data:'verify',ports:[{postMessage(value){messages.push(JSON.parse(value))}}]})
    assert.equal(scripts.length,2)
    const config = () => window.geetest_42({status:'success',data:{}})
    const load = scripts[0].onload
    if (order === 'load-error') {
      scripts[0].onerror()
      config()
      load()
      assert.equal(starts,0)
    } else {
      for (const f of configFirst ? [config,load] : [load,config]) f()
      assert.equal(starts,1)
      if (order === 'success-close' || order === 'missing') handlers.success()
      if (order === 'error') handlers.error()
      handlers.close()
      handlers.success()
      button.onclick()
    }
    assert.equal(messages.length,1)
    if (order === 'cancel') assert.deepEqual(messages[0],{type:'close'})
    else if (order.endsWith('error')) assert.deepEqual(messages[0],{type:'error'})
    else if (order === 'missing') assert.deepEqual(messages[0],{type:'success'})
    else assert.deepEqual(messages[0],{type:'success',...data})
  }
}
console.log('12 offline widget callback checks passed')
