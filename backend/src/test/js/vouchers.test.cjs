const assert=require('node:assert/strict');
const {env,root}=require('./frontend-test-env.cjs');
const fs=require('node:fs');
const vm=require('node:vm');
const path=require('node:path');

const {context,el}=env('explore');
const invoice={voucherCode:'MOCHI10',discountAmount:100000,roomSubtotal:1200000,bookedRoomTotal:1200000,
    extensionTotal:300000,overstayTotal:50000,roomTotal:1450000};
assert.equal(context.validHourlyInvoice({...invoice,pricePerHour:300000,billedHours:4}),true);
assert.equal(context.validNightlyInvoice({...invoice,pricePerNight:600000,nights:2,checkinDate:'2031-01-01',checkoutDate:'2031-01-03'}),true);
assert.equal(context.validStayCharges({...invoice,roomTotal:1550000},1200000),false);
assert.equal(context.validStayCharges({...invoice,discountAmount:1300000,roomTotal:250000},1200000),false);
assert.equal(context.validStayCharges({...invoice,discountAmount:-1,roomTotal:1550001},1200000),false);
assert.equal(context.validStayCharges({roomTotal:1200000},1200000),true);

context.window.history={replaceState(){}};
context.window.location.search='?room=1';
for(const name of ['guest-room-search','guest-quotes'])
    vm.runInContext(fs.readFileSync(path.join(root,name+'.js'),'utf8'),context);
vm.runInContext('roomSearchState.detail={roomId:1}',context);
el('room-search-mode').value='Night';
el('room-search-checkin-date').value='2031-01-01';
el('room-search-checkout-date').value='2031-01-03';
el('room-search-guests').value='2';
assert.equal(context.guestQuoteRequest().voucherCode,undefined);
el('guest-quote-voucher').value=' mochi10 ';
const body=context.guestQuoteRequest();
assert.equal(body.voucherCode,'MOCHI10');
assert.equal(body.discountAmount,undefined);
el('guest-quote-ack').checked=true;
el('guest-quote-voucher').events.input();
assert.equal(el('guest-quote-ack').checked,false);
assert.equal(el('guest-quote-panel').hidden,true);
assert.equal(el('guest-quote-review').disabled,true);
console.log('Voucher entry and invoice checks passed.');
el('guest-quote-voucher').value='MÃ SAI';
assert.throws(()=>context.guestQuoteRequest({reportErrors:true}),/Bắt đầu mã/);
assert.equal(el('guest-quote-voucher').getAttribute('aria-invalid'),'true');
el('guest-quote-voucher').events.input();
assert.equal(el('guest-quote-voucher-error').hidden,true);

(async()=>{
    const admin=env('vouchers');
    const field=id=>admin.el('voucher-'+id);
    const {context:c}=admin;
    c.checkLogin=async()=>({role:'admin'});
    c.openModal=()=>{};
    c.closeModal=()=>{};
    c.successToast=()=>{};
    field('maxDiscount').parentElement=admin.el('max-wrapper');
    field('form').elements=[];
    const row={code:'SAVE',voucherId:3,revision:2,propertyId:42,propertyName:'Đà Lạt',enabled:true,discountType:'Fixed',
        startsAt:'2026-01-01T10:00',endsAt:'2031-01-01T10:00',discountValue:50000,minRoomTotal:0,totalLimit:20,
        accountLimit:2,usedCount:3,held:1,released:1};
    c.apiGet=async path=>path==='/admin/properties'?[{propertyId:42,propertyName:'Đà Lạt'}]:[row];
    await admin.events.DOMContentLoaded();
    assert.match(field('list').textContent,/Còn 16 \/ 20 lượt/);
    field('new').events.click();
    const submit=()=>field('form').events.submit({preventDefault(){}});
    for(const id of ['discountValue','minRoomTotal','totalLimit','accountLimit'])field(id).value=String(field(id).value);
    await submit();
    assert.equal(admin.writes.length,0);
    assert.equal(field('code').getAttribute('aria-invalid'),'true');
    field('code').value='test10';
    field('maxDiscount').value='100000';
    field('startsAt').value='2031-01-01T10:00';
    field('endsAt').value='2031-01-02T10:00';
    await submit();
    assert.equal(admin.writes[0].body.code,'TEST10');
    assert.equal(admin.writes[0].body.maxDiscount,100000);
    field('list').children[0].children.at(-1).events.click();
    assert.equal(field('code').readOnly,true);
    assert.equal(field('maxDiscount').disabled,true);
    for(const id of ['discountValue','minRoomTotal','totalLimit','accountLimit'])field(id).value=String(field(id).value);
    field('enabled').value='off';
    await submit();
    assert.equal(admin.writes[1].endpoint,'/admin/vouchers/3');
    assert.equal(admin.writes[1].body.enabled,false);
    assert.equal(admin.writes[1].body.revision,2);
    assert.equal(admin.writes[1].body.maxDiscount,null);
    console.log('Voucher admin display, validation, creation and pause checks passed.');
})().catch(error=>{console.error(error);process.exitCode=1;});
