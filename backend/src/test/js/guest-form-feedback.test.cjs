const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path'), vm = require('node:vm');
const {env,root,Element} = require('./frontend-test-env.cjs');
const nextTurn = () => new Promise(resolve=>setImmediate(resolve));
function booking(){
    const e = env('explore');
    e.context.window.history = {replaceState(){}};
    for (const file of ['guest-room-search','guest-quotes','guest-confirmation'])
        vm.runInContext(fs.readFileSync(path.join(root,file+'.js'),'utf8'),e.context);
    const field = key=>e.el('guest-confirm-'+key);
    const quote = {quoteId:'abc',version:1,state:'Open',bookingEnabled:true,guests:2,
        expiresAt:new Date(Date.now()+600000).toISOString(),room:{},lineItems:[],selection:{},terms:{},stayPolicy:{}};
    const show = ()=>{e.context.showGuestQuote({...quote});e.el('guest-quote-ack').checked=true;e.context.quoteControls();};
    return {...e,field,show};
}
(async()=>{
    const {context,field,show,writes,el} = booking();
    let member={userId:12,role:'customer',fullName:'An',phone:'0900000001',email:'a@example.org'};
    context.checkLogin=async()=>member;
    show();await nextTurn();
    assert.equal(field('name').value,'An');
    assert.equal(field('email').value,member.email);
    for(const [key,value] of Object.entries({name:'  ',phone:'123',email:'wrong',companions:'An\nBình'})){
        field(key).value=value;field(key).events.input();
    }
    await context.confirmGuestBooking();
    assert.equal(writes.length,0);assert.equal(field('name').focused,true);
    assert.match(field('errors').textContent,/4 mục/);
    for(const key of ['name','phone','email','companions']){
        assert.equal(field(key).getAttribute('aria-invalid'),'true');
        assert.ok(field(key+'-error').textContent);
    }
    field('phone').value='1234';field('phone').events.input();
    assert.equal(field('phone').getAttribute('aria-invalid'),'true');
    field('name').value='Đặt hộ';field('name').events.input();
    field('email').value='';field('email').events.input();
    assert.match(field('errors').textContent,/2 mục/);
    show();await nextTurn();
    assert.equal(field('name').value,'Đặt hộ');assert.equal(field('email').value,'');
    field('phone').value='0912345678';field('companions').value='';
    assert.equal(context.confirmationBody().contact.email,'');
    member={userId:15,role:'customer',fullName:'Mai',phone:'0901234567',email:'a'.repeat(96)+'@example.org'};
    await context.confirmGuestBooking();
    assert.equal(writes.length,0);assert.equal(field('name').value,'');
    assert.equal(el('guest-quote-ack').checked,false);
    show();await nextTurn();
    assert.equal(field('name').value,'Mai');assert.equal(field('email').value,'');
    assert.match(field('profile').textContent,/100/);
    const late=booking();let finish;
    late.context.checkLogin=()=>new Promise(resolve=>{finish=resolve;});
    late.show();late.field('name').value='Khách khác';late.field('name').events.input();
    finish(member);await nextTurn();
    assert.equal(late.field('name').value,'Khách khác');assert.equal(late.field('phone').value,member.phone);
    late.show();late.context.confirmationChanged();finish({...member,userId:45,phone:'0999999999'});await nextTurn();
    assert.equal(late.field('phone').value,member.phone);

    const p=env('profile');
    const form=p.el('profile-edit-form');form.append(new Element('button'));
    p.context.checkLogin=async()=>({...member,username:'mai',city:'Hà Nội',birthDate:'2000-01-01'});
    await p.events.DOMContentLoaded();
    p.el('edit-fullName').value='  ';p.el('edit-phone').value='abc';p.el('edit-birthDate').value='2099-01-01';
    await form.events.submit({preventDefault(){}});
    assert.equal(p.writes.length,0);assert.equal(p.el('edit-fullName').focused,true);
    assert.equal(p.el('edit-birthDate').getAttribute('aria-invalid'),'true');
    assert.equal(p.el('edit-phone').getAttribute('aria-invalid'),'true');
    const search=booking();
    const get=id=>search.el('room-search-'+id);
    get('mode').value='Night';
    get('guests').value='0';
    get('checkin-date').value='2031-01-15';
    get('checkout-date').value='2031-01-15';
    get('min').value='250000';get('max').value='100000';
    let reads=0;
    search.context.roomPublicRead=async()=>{reads++;};
    await search.context.submitRoomSearch();
    assert.equal(reads,0);assert.equal(get('guests').focused,true);
    assert.match(get('errors').textContent,/3 mục/);
    get('guests').value='1';get('guests').events.input();
    assert.match(get('errors').textContent,/2 mục/);
    get('mode').value='Hour';get('now').checked=true;
    get('duration').value='0';
    await search.context.submitRoomSearch();
    assert.equal(get('checkout-date-error').hidden,true);
    assert.equal(get('duration-error').hidden,false);
    assert.equal(reads,0);

    const services=env('explore');
    vm.runInContext(fs.readFileSync(path.join(root,'guest-service-picker.js'),'utf8'),services.context);
    const Picker=vm.runInContext('GuestServicePicker',services.context);
    const selection={unit:'Night',start:'2031-01-15T14:00',end:'2031-01-17T12:00'};
    const picker=new Picker(services.el('items'),()=>selection,()=>{});
    picker.items=[{serviceId:4,serviceName:'Bữa ăn',unit:'use',unitLabel:'suất',maxQuantity:4,
        weekdays:[3],opensAt:'10:00',closesAt:'20:00',unitPrice:50000}];
    picker.render();
    const row=picker.rows.get(4);
    row.check.checked=true;row.check.events.change();
    row.quantity.value='5';row.time.value='';
    assert.throws(()=>picker.requests(true),/Số lượng/);
    assert.equal(row.quantity.focused,true);
    assert.match(picker.summary.textContent,/2 mục/);
    row.quantity.value='2';row.time.value='2031-01-16T14:00';row.time.events.input();
    assert.match(row.errors.time.textContent,/ngày cơ sở/);
    row.time.value='2031-01-15T16:00';row.time.events.input();
    assert.equal(picker.summary.hidden,true);
    selection.start='2031-01-15T17:00';
    picker.render(true);
    assert.equal(picker.rows.get(4).quantity.value,'2');
    assert.equal(picker.rows.get(4).time.value,'2031-01-15T16:00');
    assert.match(picker.rows.get(4).errors.time.textContent,/kỳ lưu trú/);
    picker.none.checked=true;picker.none.events.change();
    assert.equal(picker.summary.hidden,true);

    const receipt=booking();
    receipt.context.reservationText({reference:'HS-123',bookingId:1,status:'PendingPayment',amountDue:240000});
    receipt.context.askConfirmation=async message=>{
        assert.match(message,/HS-123/);assert.match(message,/240.000/);return false;
    };
    await receipt.field('cancel').events.click();
    assert.equal(receipt.writes.length,0);
    console.log('PASS search, service limits, retained choices, cancellation prompt');
    console.log('PASS booking errors, autofill, optional email, account isolation, slow profile and invalid profile');
})().catch(error=>{console.error(error);process.exitCode=1;});
