const assert=require('node:assert/strict');
const fs=require('node:fs'),path=require('node:path');
const {env,root}=require('./frontend-test-env.cjs');

function navigation(role) {
    const e=env('shell');
    e.context.window.location={pathname:'/pages/account.html',search:''};
    e.context.window.matchMedia=()=>({matches:false,addEventListener(){}});
    e.context.document.body.classList.toggle=()=>{};
    e.context.MutationObserver=class {observe(){}};
    e.el('app-sidebar').after=()=>{};
    e.el('account-controls').prepend=node=>e.el('account-controls').children.unshift(node);
    e.context.loadShellProperties=async()=>{};
    e.context.syncModalAccessibility=()=>{}; // Focus behavior has its own DOM fixture/suite.
    e.context.initializeShell({role});
    return e.el('app-sidebar').querySelectorAll('a').map(node=>node.href).filter(Boolean);
}
const customer=navigation('customer');
for(const route of ['reserve.html','explore.html','account.html','guest-bookings.html','assistant.html'])assert.ok(customer.includes(route));
for(const route of ['bookings','customers','services','checkin','checkout','rooms','statistics','rag-documents'])
    assert.ok(!customer.some(href=>href.startsWith(route+'.html')),'Customer menu exposes '+route);
const admin=navigation('admin');
for(const route of ['statistics.html','rooms.html','rag-documents.html','bookings.html'])assert.ok(admin.includes(route));

for(const page of ['landing','explore','assistant','policies','guest-bookings']) {
    const html=fs.readFileSync(path.join(root,'../pages',page+'.html'),'utf8');
    assert.match(html,/<header[^>]+data-site-header\b/,'Missing public navigation host: '+page);
    assert.ok(html.includes('src="../js/public-header.js"'));
}
const nav=fs.readFileSync(path.join(root,'public-header.js'),'utf8').match(/<nav class="stay-top-nav"[\s\S]*?<\/nav>/)?.[0];
assert.ok(nav.includes('href="reserve.html"'));
assert.ok(nav.includes('href="support.html"'));
assert.ok(!/href="(?:bookings|services|customers|checkin|checkout)\.html/.test(nav));
console.log('PASS customer shell hides all operational menus, admin keeps operations and public navigation uses supported destinations');
