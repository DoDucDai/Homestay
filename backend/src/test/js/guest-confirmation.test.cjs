const assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs'),path=require('node:path');
const {env,root}=require('./frontend-test-env.cjs');
function setup(){
 const e=env('explore');e.context.window.location.search='?room=1';e.context.window.history={replaceState:(_a,_b,url)=>e.url=url};e.context.crypto={randomUUID:()=> '01234567-0123-0123-0123-012345678901'};
 const storage=new Map();e.context.sessionStorage={getItem:k=>storage.get(k),setItem:(k,v)=>storage.set(k,v),removeItem:k=>storage.delete(k)};
 for(const name of ['guest-room-search.js','guest-quotes.js','guest-confirmation.js'])vm.runInContext(fs.readFileSync(path.join(root,name),'utf8'),e.context);
 e.context.checkLogin=async()=>({userId:2,role:'customer'});e.el('guest-confirm-name').value='Alice';e.el('guest-confirm-phone').value='0901234567';e.el('guest-confirm-email').value='alice@example.org';e.el('guest-confirm-companions').value='Bob';return e;
}
const quote={quoteId:'01234567-0123-0123-0123-012345678901',version:1,state:'Open',bookingEnabled:true,expiresAt:'2031-01-15T10:10Z',grandTotal:250000,serviceTotal:0,additionalFees:0,room:{roomId:1,roomName:'Room One',roomCode:'One',facts:{verified:true}},guests:2,selection:{billingUnit:'Hour',startMode:'Scheduled',scheduledStartAt:'2031-01-15T13:00+07:00',scheduledEndAt:'2031-01-15T15:00+07:00'},lineItems:[{label:'Package',quantity:1,unitPrice:250000,total:250000}],stayPolicy:{nightCheckin:'14:00',nightCheckout:'12:00',graceMinutes:30},terms:{version:'pay-now-v2',deposit:'Thanh toán đủ tiền trong 15 phút'}};
const receipt={success:true,bookingId:11,reference:'HS-ABCD',status:'PendingPayment',amountDue:250000,holdExpiresAt:'2031-01-15T10:15+07:00',scheduledStartAt:'2031-01-15T13:00+07:00',scheduledEndAt:'2031-01-15T15:00+07:00',paymentAvailable:false,message:'Đã giữ chỗ, chưa thanh toán'};
(async()=>{
 const e=setup();e.context.showGuestQuote(quote);assert.equal(e.el('guest-confirm-submit').disabled,true);
 e.el('guest-quote-ack').checked=true;e.context.quoteControls();assert.equal(e.el('guest-confirm-submit').disabled,false);
 let pending=[],calls=[];e.context.apiPost=(endpoint,body,key)=>{calls.push({endpoint,body,key});return new Promise((resolve,reject)=>pending.push({resolve,reject}));};
 const first=e.context.confirmGuestBooking();await e.context.confirmGuestBooking();await new Promise(resolve=>setImmediate(resolve));assert.equal(calls.length,1);assert.equal(calls[0].endpoint,'/guest/bookings');assert.equal(calls[0].body.contact.fullName,'Alice');assert.equal(calls[0].body.grandTotal,undefined);assert.equal(calls[0].body.customerId,undefined);assert.equal(calls[0].body.acceptedTerms,true);assert.equal(calls[0].key,'01234567-0123-0123-0123-012345678901');assert.equal(e.el('guest-confirm-contact').disabled,true);
 pending.shift().reject(Error('Lost response'));await first;assert.match(e.el('guest-confirm-status').textContent,/có thể đã được ghi nhận/);assert.match(e.el('guest-confirm-submit').textContent,/gửi lại/);
 e.el('guest-confirm-name').value='Changed DOM';const retry=e.context.confirmGuestBooking();assert.equal(calls.length,2);assert.equal(calls[1].key,calls[0].key);assert.equal(calls[1].body.contact.fullName,'Alice');pending.shift().resolve(receipt);await retry;
 assert.equal(e.el('guest-confirm-submit').disabled,true);assert.equal(e.el('guest-quote-create').disabled,false);assert.match(e.el('guest-confirm-receipt').textContent,/HS-ABCD/);assert.match(e.el('guest-confirm-receipt').textContent,/Chưa xác nhận/);assert.match(e.el('guest-confirm-receipt').textContent,/server ghi nhận/);assert.equal(e.el('guest-confirm-cancel').hidden,false);
 const cancel=e.context.cancelGuestHold();assert.equal(calls[2].endpoint,'/guest/bookings/11/cancel-hold');pending.shift().resolve({...receipt,status:'Cancelled'});await cancel;assert.match(e.el('guest-confirm-receipt').textContent,/Đã hủy/);assert.equal(e.el('guest-confirm-cancel').hidden,true);
 e.context.showGuestQuote({...quote,version:2,state:'Open',bookingEnabled:true,bookingId:null});assert.equal(e.el('guest-confirm-contact').disabled,false);e.el('guest-quote-ack').checked=true;e.el('guest-confirm-name').value='Alice';
 const changed=e.context.confirmGuestBooking();await new Promise(resolve=>setImmediate(resolve));pending.shift().reject(Object.assign(Error('Price changed'),{status:409,replacementQuote:{...quote,version:3,grandTotal:280000,state:'Open',bookingEnabled:true,bookingId:null}}));await changed;assert.equal(e.el('guest-quote-ack').checked,false);assert.equal(e.el('guest-confirm-submit').disabled,true);assert.match(e.el('guest-confirm-status').textContent,/xác nhận lại/);
 assert.equal(e.el('guest-quote-create').disabled,false);e.el('guest-quote-ack').checked=true;e.context.quoteControls();assert.equal(e.el('guest-quote-review').disabled,false);assert.equal(e.el('guest-confirm-submit').disabled,false);
 e.context.showGuestQuote({...quote,bookingEnabled:false,state:'Open',bookingId:null});e.el('guest-quote-ack').checked=true;e.context.quoteControls();assert.equal(e.el('guest-confirm-submit').disabled,true);assert.match(e.el('guest-confirm-notice').textContent,/Liên hệ cơ sở/);
 e.context.apiGet=async()=>({...receipt,status:'Expired'});await e.context.restoreGuestReservation(11);assert.match(e.el('guest-confirm-receipt').textContent,/hết hạn/);assert.equal(e.el('guest-confirm-cancel').hidden,true);
 // A poll from a previous choice cannot turn a newly selected quote into that old reservation.
 let finishPoll;e.context.apiGet=()=>new Promise(resolve=>{finishPoll=resolve;});const stale=e.context.restoreGuestReservation(11);
 e.context.confirmationChanged();e.context.showGuestQuote({...quote,quoteId:'new-quote',state:'Open',bookingEnabled:true,bookingId:null});
 finishPoll(receipt);await stale;assert.equal(e.el('guest-confirm-receipt').hidden,true);e.el('guest-quote-ack').checked=true;e.context.quoteControls();assert.equal(e.el('guest-confirm-submit').disabled,false);
 // Cancellation also invalidates an already-running status poll.
 e.context.reservationText(receipt);const beforeCancel=e.context.restoreGuestReservation(11),finishBeforeCancel=finishPoll;
 const cancelAgain=e.context.cancelGuestHold();pending.shift().resolve({...receipt,status:'Cancelled'});await cancelAgain;
 finishBeforeCancel(receipt);await beforeCancel;assert.match(e.el('guest-confirm-receipt').textContent,/Đã hủy/);assert.equal(e.el('guest-confirm-cancel').hidden,true);
 // After a reload, a reused key with edited contact must reconcile to its existing owned booking.
 e.context.showGuestQuote({...quote,quoteId:'retry-quote',state:'Open',bookingEnabled:true,bookingId:null});e.el('guest-quote-ack').checked=true;e.context.apiGet=async()=>receipt;
 const reconcile=e.context.confirmGuestBooking();await new Promise(resolve=>setImmediate(resolve));pending.shift().reject(Object.assign(Error('Existing request'),{status:409,code:'IDEMPOTENCY_MISMATCH',bookingId:11}));await reconcile;
 assert.match(e.el('guest-confirm-receipt').textContent,/HS-ABCD/);assert.equal(e.el('guest-confirm-submit').disabled,true);
 const transport=setup();let sent;transport.context.getCsrfToken=async()=>({token:'csrf',headerName:'X-CSRF-TOKEN'});transport.context.fetch=async(_url,options)=>{sent=options;return {ok:true,json:async()=>({success:true})};};
 await transport.context.apiRequest('/guest/bookings','POST',{quoteId:'owned'},'stable-key-123456');assert.equal(sent.headers['Idempotency-Key'],'stable-key-123456');assert.equal(sent.headers['X-CSRF-TOKEN'],'csrf');assert.equal(sent.credentials,'include');
 assert.ok(calls.every(call=>!call.endpoint.includes('/pay')));console.log('PASS unpaid hold UI, acceptance, double click, stable idempotency, frozen payload, unlocked controls, stale polls, reconciliation, cancellation, expiry and closed payment gate');
})().catch(error=>{console.error(error);process.exitCode=1;});
