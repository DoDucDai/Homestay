// NOTE KIỂM THỬ: Kiểm tra client chỉ tin phiên từ server, gửi cookie/CSRF đúng, xử lý hết phiên và không lấy quyền từ storage giả.
// Code chạy bằng Node trong môi trường giả để kiểm tra frontend; các assert so kết quả thực tế với kết quả mong đợi.
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');
const frontend = path.resolve(__dirname, '../../../../frontend/js');
const apiCode = fs.readFileSync(path.join(frontend, 'api.js'), 'utf8');
const response = (status, data) => ({ ok: status >= 200 && status < 300, status, json: async () => data });
const deferred = () => { let resolve; const promise = new Promise(r => { resolve = r; }); return { promise, resolve }; };
const user = { userId: 2, fullName: 'Staff', role: 'customer' };
let passed = 0;
function environment(handler, login = false) {
    const calls = [], redirects = [], events = {}, elements = new Map(), windowEvents = {}, timers = [];
    const formEvents = {};
    const control = id => ({id,value:'',style:{},textContent:'',dataset:{},events:{},attributes:{},disabled:false,
        setAttribute(name,value){this.attributes[name]=value;},getAttribute(name){return this.attributes[name]??null;},
        addEventListener(name,fn){this.events[name]=fn;},focus(){this.focused=true;}});
    const submit = control('login-submit');
    const form = { ...control('login-form'),addEventListener: (name, fn) => { formEvents[name] = fn; }, querySelector: () => submit };
    for (const id of ['username','password','password-toggle','alert-message','username-error','password-error','login-spinner','login-status','login-submit-label']) elements.set(id, control(id));
    const context = vm.createContext({
        fetch: async (url, options) => { calls.push({ url, options }); return handler(url, options); },
        window: { location: { pathname: login ? '/pages/login.html' : '/pages/rooms.html', search: '', replace: url => redirects.push(url) }, addEventListener(name,fn) {windowEvents[name]=fn;} },
        sessionStorage: { getItem: () => '{"role":"admin"}', removeItem() {}, setItem() { throw new Error('Must not store auth in sessionStorage'); } },
        document: { getElementById: id => id === 'login-form' ? (login ? form : null) : elements.get(id), addEventListener: (name, fn) => { events[name] = fn; } },
        setTimeout: fn => {timers.push(fn);return timers.length;}, URL, URLSearchParams, console
    });
    vm.runInContext(apiCode, context);
    vm.runInContext(fs.readFileSync(path.join(frontend,'form-feedback.js'),'utf8'),context);
    return { context, calls, redirects, events, elements, formEvents, submit, windowEvents, timers };
}
function pass(name) { passed++; console.log('PASS ' + name); }
(async () => {
    let env = environment(async () => response(401, { message: 'Please log in' }));
    await assert.rejects(env.context.apiGet('/rooms'));
    assert.equal(env.calls.length, 1); assert.equal(env.calls[0].url, '/api/auth/me');
    assert.equal(env.redirects[0], 'login.html?next=%2Fpages%2Frooms.html');
    pass('forged browser storage cannot authorize a protected request');

    env=environment(async()=>response(200,{success:true,authenticated:false,user:null}));
    env.context.window.location.pathname='/pages/landing.html';
    assert.equal(await env.context.checkLogin(),null);
    assert.equal(env.redirects.length,0);
    assert.equal(env.calls.length,1);
    assert.equal(env.calls[0].url,'/api/auth/session');
    assert.doesNotThrow(()=>env.context.openModal('missing'));
    pass('anonymous visitors remain on the public landing page without requesting protected data');

    const sessionProbe = deferred();
    let signedInOnExplore = false;
    env = environment(async () => signedInOnExplore ? response(200, { success: true, authenticated: true, user }) : sessionProbe.promise);
    env.context.window.location.pathname = '/pages/explore.html';
    const checkA = env.context.checkLogin();
    const checkB = env.context.checkLogin();
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(env.calls.length, 1);
    sessionProbe.resolve(response(200, { success: true, authenticated: false, user: null }));
    assert.deepEqual(await Promise.all([checkA, checkB]), [null, null]);
    signedInOnExplore = true;
    assert.deepEqual(await env.context.checkLogin(), user);
    assert.equal(env.calls.length, 2);
    pass('anonymous public session shares in-flight check without caching null across tabs');

    env=environment(async()=>response(401,{message:'Anonymous'}));
    env.context.window.location.pathname='/pages/assistant.html';
    assert.equal(await env.context.checkLogin(),null);
    assert.equal(env.redirects.length,0);
    assert.equal(env.calls.length,1);
    pass('anonymous visitors can view the assistant header without being redirected or requesting chat data');

    env=environment(async()=>response(401,{message:'Anonymous'}),true);
    Object.assign(env.context.window.location,{href:'http://localhost:8080/pages/login.html',origin:'http://localhost:8080',search:'?next='+encodeURIComponent('/pages/bookings.html?date=2026-11-02&mode=hours')});
    vm.runInContext(fs.readFileSync(path.join(frontend,'auth.js'),'utf8'),env.context);
    assert.equal(env.context.loginDestination({role:'admin'}),'/pages/bookings.html?date=2026-11-02&mode=hours');
    for(const next of ['https://evil.example/pages/rooms.html','//evil.example/pages/rooms.html','/api/customers','javascript:alert(1)']) {
        env.context.window.location.search='?next='+encodeURIComponent(next);
        assert.equal(env.context.loginDestination(),'landing.html');
    }
    assert.equal(env.context.loginDestination({role:'customer'}),'landing.html');
    env.context.window.location.search='?next='+encodeURIComponent('/pages/bookings.html');
    assert.equal(env.context.loginDestination({role:'customer'}),'landing.html');
    pass('post-login destination preserves admin context, sends customers home by default and rejects unsafe redirects');

    const pending = deferred();
    env = environment(async url => url.endsWith('/me') ? pending.promise : response(200, []));
    const loading = env.context.apiGet('/rooms');
    await Promise.resolve(); assert.equal(env.calls.length, 1);
    pending.resolve(response(200, { success: true, user })); await loading;
    assert.equal(env.calls[1].url, '/api/rooms');
    assert.ok(env.calls.every(call => call.options.credentials === 'include'));
    pass('protected loading waits for server me and sends cookie credentials');

    let writes = 0, tokens = 0;
    env = environment(async (url, options) => {
        if (url.endsWith('/me')) return response(200, { success: true, user });
        if (url.endsWith('/csrf')) return response(200, { success: true, token: 'token-' + ++tokens, headerName: 'X-CSRF-TOKEN' });
        writes++;
        assert.equal(options.headers['X-CSRF-TOKEN'], 'token-' + tokens);
        return writes === 1 ? response(403, { code: 'CSRF_INVALID', message: 'Reload token' }) : response(200, { success: true });
    });
    await assert.rejects(env.context.apiPost('/bookings', { customerId: 1 }), /Reload token/);
    assert.equal(writes, 1);
    await env.context.apiPost('/bookings', { customerId: 1 });
    assert.equal(tokens, 2); assert.equal(writes, 2);
    pass('writes carry CSRF; explicit retry refreshes rejected token without automatic duplicate writes');

    env = environment(async url => url.endsWith('/me') ? response(200, { success: true, user })
        : url.endsWith('/csrf') ? response(200, { token: 'token', headerName: 'X-CSRF-TOKEN' })
        : response(403, { code: 'FORBIDDEN', message: 'No permission' }));
    await assert.rejects(env.context.apiDelete('/rooms/1'), error => error.status === 403 && error.message === 'No permission');
    assert.equal(env.redirects.length, 0);
    pass('403 preserves the server permission message without a login loop');

    env = environment(async url => url.endsWith('/me') ? response(200, { success: true, user })
        : response(401, { code: 'UNAUTHENTICATED', message: 'Expired' }));
    await assert.rejects(env.context.apiPost('/bookings', {}));
    assert.equal(env.redirects[0], 'login.html?next=%2Fpages%2Frooms.html');
    assert.equal(env.calls.filter(call => call.url === '/api/bookings').length, 0);
    pass('expiry while obtaining a CSRF token redirects before submitting a mutation');

    writes = 0;
    env = environment(async url => {
        if (url.endsWith('/me')) return response(200, { success: true, user });
        if (url.endsWith('/csrf')) return response(200, { token: 'token', headerName: 'X-CSRF-TOKEN' });
        writes++; throw new Error('Connection lost');
    });
    await assert.rejects(env.context.apiPost('/checkout/1', {}), /Connection lost/);
    assert.equal(writes, 1);
    pass('a lost checkout response is not retried automatically');

    let loggedOut = false;
    env = environment(async url => {
        if (url.endsWith('/me')) return loggedOut ? response(401, { message: 'Expired' }) : response(200, { success: true, user });
        if (url.endsWith('/csrf')) return response(200, { token: 'token', headerName: 'X-CSRF-TOKEN' });
        assert.equal(url, '/api/auth/logout'); loggedOut = true; return response(200, { success: true });
    });
    await env.context.apiPost('/auth/logout');
    await assert.rejects(env.context.apiGet('/rooms'));
    assert.equal(env.calls.filter(call => call.url.endsWith('/me')).length, 2);
    assert.equal(env.redirects[0], 'login.html?next=%2Fpages%2Frooms.html');
    pass('logout calls the server then clears cached identity and rechecks me');

    const loginPending = deferred(); writes = 0;
    let signedIn = false;
    env = environment(async url => {
        if (url.endsWith('/me')) return signedIn ? response(200, { success: true, user }) : response(401, { message: 'Anonymous' });
        if (url.endsWith('/csrf')) return response(200, { token: 'token', headerName: 'X-CSRF-TOKEN' });
        writes++; return loginPending.promise;
    }, true);
    vm.runInContext(fs.readFileSync(path.join(frontend, 'auth.js'), 'utf8'), env.context);
    await env.events.DOMContentLoaded();
    env.elements.get('username').value = ' customer ';
    env.elements.get('password').value = '  keep password spaces  ';
    const submitEvent = { preventDefault() {} };
    const first = env.formEvents.submit(submitEvent);
    await env.formEvents.submit(submitEvent);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(writes, 1);
    const loginCall = env.calls.find(call => call.url.endsWith('/auth/login'));
    assert.equal(JSON.parse(loginCall.options.body).password, '  keep password spaces  ');
    assert.equal(JSON.parse(loginCall.options.body).username, 'customer');
    signedIn = true;
    loginPending.resolve(response(200, { success: true, user })); await first;
    assert.equal(env.elements.get('password').value, ''); assert.equal(env.redirects[0], 'landing.html');
    pass('login preserves password spaces, prevents double submit and does not store auth in browser storage');
    env = environment(async () => response(200, {success:true,user}), true);
    vm.runInContext(fs.readFileSync(path.join(frontend,'auth.js'),'utf8'),env.context);
    await env.events.DOMContentLoaded();
    assert.equal(env.redirects[0],'landing.html');assert.equal(env.calls.filter(c=>c.url.endsWith('/login')).length,0);
    pass('login with an existing server session returns home without resubmitting credentials');

    const oldResponse=deferred();
    env=environment(async url=>url.endsWith('/me')?response(200,{success:true,user}):oldResponse.promise);
    const oldRequest=env.context.apiGet('/rooms');await new Promise(resolve=>setImmediate(resolve));
    await env.context.checkLogin(true);oldResponse.resolve(response(401,{message:'Old session expired'}));
    await assert.rejects(oldRequest,/Phiên đã thay đổi/);assert.equal(env.redirects.length,0);
    assert.equal(vm.runInContext('currentUser.role',env.context),'customer');
    pass('late 401 from an older request cannot invalidate a newly verified server session');

    const oldToken=deferred();
    env=environment(async url=>url.endsWith('/me')?response(200,{success:true,user}):url.endsWith('/csrf')?oldToken.promise:response(200,{success:true}));
    const oldWrite=env.context.apiPost('/bookings',{});await new Promise(resolve=>setImmediate(resolve));await env.context.checkLogin(true);
    oldToken.resolve(response(200,{token:'old-token',headerName:'X-CSRF-TOKEN'}));
    await assert.rejects(oldWrite,/Phiên đã thay đổi/);assert.equal(env.calls.filter(c=>c.url==='/api/bookings').length,0);
    await env.context.apiPost('/bookings',{});assert.equal(env.calls.filter(c=>c.url==='/api/bookings').length,1);
    pass('session revalidation cancels a queued write waiting on an older CSRF request');
    const authCode=fs.readFileSync(path.join(frontend,'auth.js'),'utf8');
    const probe=deferred();env=environment(async()=>probe.promise,true);vm.runInContext(authCode,env.context);
    const checking=env.events.DOMContentLoaded();await env.formEvents.submit(submitEvent);assert.equal(env.submit.disabled,true);assert.equal(env.calls.filter(c=>c.url.endsWith('/login')).length,0);
    probe.resolve(response(401,{message:'Anonymous'}));await checking;assert.equal(env.submit.disabled,false);
    await env.formEvents.submit(submitEvent);assert.equal(env.elements.get('username').getAttribute('aria-invalid'),'true');assert.equal(env.elements.get('username-error').hidden,false);assert.equal(env.calls.filter(c=>c.url.endsWith('/login')).length,0);
    pass('login session loading gates submission; empty credentials show linked field errors without a POST');

    env=environment(async url=>url.endsWith('/me')?response(401,{message:'Anonymous'}):url.endsWith('/csrf')?response(200,{token:'token',headerName:'X-CSRF-TOKEN'}):response(401,{message:'Wrong credentials'}),true);
    vm.runInContext(authCode,env.context);await env.events.DOMContentLoaded();env.elements.get('username').value='admin';env.elements.get('password').value='  keep spaces  ';
    env.elements.get('password-toggle').events.click();assert.equal(env.elements.get('password').type,'text');assert.equal(env.elements.get('password-toggle').getAttribute('aria-pressed'),'true');
    await env.formEvents.submit(submitEvent);assert.equal(env.elements.get('password').type,'password');assert.equal(env.elements.get('password').value,'  keep spaces  ');assert.equal(env.elements.get('alert-message').textContent,'Wrong credentials');assert.equal(env.elements.get('alert-message').getAttribute('role'),'alert');assert.equal(env.submit.disabled,false);assert.equal(env.redirects.length,0);
    pass('password visibility is explicit; a login rejection remasks the unchanged password and preserves the server error');

    env.elements.get('password-toggle').events.click();env.windowEvents.pagehide();assert.equal(env.elements.get('password').value,'');assert.equal(env.elements.get('password').type,'password');
    env.windowEvents.pageshow({persisted:true});await new Promise(resolve=>setImmediate(resolve));assert.equal(env.calls.filter(c=>c.url.endsWith('/me')).length,2);assert.equal(env.calls.filter(c=>c.url.endsWith('/login')).length,1);
    pass('leaving login clears/remasks the password; restoring it rechecks the session without resubmitting credentials');

    const oldProbe=deferred();let checks=0;env=environment(async()=>++checks===1?oldProbe.promise:response(401,{message:'Anonymous'}),true);vm.runInContext(authCode,env.context);
    const firstCheck=env.events.DOMContentLoaded();await env.context.initializeLoginSession(true);oldProbe.resolve(response(200,{success:true,user}));await firstCheck;
    assert.equal(env.redirects.length,0);assert.equal(env.submit.disabled,false);
    pass('a stale login-session result cannot redirect or lock the latest anonymous form');
    env=environment(async()=>response(503,{message:'Auth offline'}),true);vm.runInContext(authCode,env.context);await env.events.DOMContentLoaded();
    assert.equal(env.submit.disabled,false);env.context.loginMessage('A newer login failure');env.timers.forEach(fn=>fn());
    assert.equal(env.elements.get('alert-message').style.display,'block');assert.equal(env.elements.get('alert-message').textContent,'A newer login failure');
    pass('an unavailable session probe leaves login usable; its old alert timer cannot hide a newer error');
    console.log('SEC-01/FE-05 frontend: ' + passed + ' groups passed (mock fetch/DOM).');
})().catch(error => { console.error(error); process.exitCode = 1; });
