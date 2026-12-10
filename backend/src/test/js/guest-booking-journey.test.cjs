const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');
const {env,Element,root}=require('./frontend-test-env.cjs');

const e=env('explore');
e.context.guestPaymentView=true;
e.context.bookingTime=(booking,which)=>booking[which];
vm.runInContext(fs.readFileSync(path.join(root,'guest-bookings-page.js'),'utf8'),e.context);

const booking={bookingId:7,checkin:'14:00 18/01/2031',checkout:'11:00 19/01/2031',propertyName:'Cơ sở A',propertyAddress:'Địa chỉ thử'};
const ledger=new Element('section'), changes=new Element('section');
const extension=new Element('details'), summary=new Element('summary');
summary.scrollIntoView=()=>{};
extension.className='guest-stay-extension';
extension.append(summary);
changes.append(extension);
const render=(status,payments=[])=>e.context.guestStayJourney({...booking,status},payments,ledger,changes);

const confirmed=render('Confirmed');
assert.match(confirmed.textContent,/Cơ sở A · Địa chỉ thử/);
assert.match(confirmed.textContent,/14:00 18\/01\/2031/);
assert.equal(confirmed.querySelectorAll('li')[0].getAttribute('aria-current'),'step');
assert.equal(confirmed.querySelector('a').href,'support.html#contact-request');
const occupied=render('CheckedIn');
assert.equal(occupied.querySelectorAll('li')[1].getAttribute('aria-current'),'step');
assert.equal(occupied.querySelector('a').href,'guest-services.html?booking=7');
const extend=occupied.querySelector('button');
(extend.events.click||extend.onclick)();
assert.equal(extension.open,true);
assert.equal(summary.focused,true);
const completed=render('CheckedOut',[{paymentId:23}]);
assert.equal(completed.querySelectorAll('li')[2].getAttribute('aria-current'),'step');
assert.equal(completed.querySelector('a').href,'documents.html?statement=23');
assert.match(render('CheckedOut').textContent,/Bảng kê chưa hiển thị/);
assert.match(render('Cancelled').textContent,/Tìm phòng khác/);
assert.match(render('PendingPayment').textContent,/Đi tới thanh toán/);
console.log('PASS guest stay actions use correct booking status, property, service and statement links');
