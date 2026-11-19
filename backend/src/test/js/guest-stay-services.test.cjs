const assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs'),path=require('node:path');
const {env,root}=require('./frontend-test-env.cjs');
(async()=>{
 const e=env('explore');e.context.window.location.search='?booking=11';e.context.crypto={randomUUID:()=> 'stable-service-key-123456'};
 const booking={bookingId:11,roomId:1,roomName:'Phòng thử',status:'CheckedIn',billingUnit:'Hour',scheduledStartAt:'2031-01-15T10:00+07:00',scheduledEndAt:'2031-01-15T12:00+07:00'};
 e.context.apiGet=async url=>url.endsWith('/service-requests')?{success:true,bookingId:11,roomId:1,bookingStatus:'CheckedIn',guests:2,requests:[]}:booking;
 for(const file of ['guest-service-picker.js','service-requests.js'])vm.runInContext(fs.readFileSync(path.join(root,file),'utf8'),e.context);
 e.context.apiGetPublicServices=async()=>[{serviceId:1,serviceName:'Dịch vụ',description:'Mô tả',group:'Tiện ích',icon:'other',unit:'use',unitLabel:'lần',unitPrice:50000,policyRevision:2,maxQuantity:10,weekdays:[1],opensAt:'09:00',closesAt:'18:00',requiresConfirmation:true}];
 vm.runInContext(fs.readFileSync(path.join(root,'guest-stay-services.js'),'utf8'),e.context);await new Promise(resolve=>setImmediate(resolve));
 const picker=vm.runInContext('guestStayPicker',e.context),row=picker.rows.get(1);picker.none.checked=false;row.check.checked=true;row.time.value='2031-01-15T10:30';e.el('guest-stay-ack').checked=true;e.context.guestStayControls();assert.equal(e.el('guest-stay-send').disabled,false);
 let resolve,reject,calls=[];e.context.apiPost=(endpoint,body,key)=>{calls.push({endpoint,body,key});return new Promise((a,b)=>{resolve=a;reject=b;});};
 const sending=e.context.sendGuestStayService();await e.context.sendGuestStayService();assert.equal(calls.length,1);assert.equal(calls[0].body.expectedUnitPrice,50000);assert.equal(calls[0].body.expectedPolicyRevision,2);
 reject(Error('Lost reply'));await sending;assert.match(e.el('guest-stay-status').textContent,/có thể đã ghi nhận/);assert.match(e.el('guest-stay-send').textContent,/gửi lại/);row.quantity.value='8';
 const retry=e.context.sendGuestStayService();assert.equal(calls[1].body.quantity,1);assert.equal(calls[1].key,calls[0].key);resolve({success:true,replayed:true});await retry;
 assert.equal(e.el('guest-stay-ack').checked,false);assert.equal(e.el('guest-stay-send').disabled,true);assert.equal(e.el('guest-stay-reload').disabled,false);
 console.log('PASS in-stay service acceptance, double click, frozen retry after uncertain write, durable key transport and refreshed status');
})().catch(error=>{console.error(error);process.exitCode=1;});
