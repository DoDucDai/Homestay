const assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs'),path=require('node:path');
const {env,root}=require('./frontend-test-env.cjs');
const invoice={ledger:{netReceived:410000,balanceDue:0},success:true,bookingId:7,billingUnit:'Hour',checkinDate:'2031-01-15',checkoutDate:'2031-01-16',
    checkinAt:'2031-01-15T10:00',checkoutAt:'2031-01-15T12:00',billedHours:2,nights:0,pricePerNight:0,pricePerHour:80000,
    hourlyPackages:{twoHours:250000,fourHours:350000,eightHours:550000},bookedRoomTotal:250000,extensionTotal:80000,
    overstayTotal:80000,roomTotal:410000,serviceTotal:0,grandTotal:410000,services:[],stayRevision:3,
    scheduledStartAt:'2031-01-15T10:00+07:00',scheduledEndAt:'2031-01-15T13:00+07:00',actualCheckinAt:'2031-01-15T10:20+07:00',
    previewedAt:'2031-01-15T13:31+07:00',stayPolicy:{graceMinutes:30,cleaningMinutes:30}};
function checkoutEnv(){
    const e=env('checkout');e.context.apiGet=async url=>url.startsWith('/checkout/preview/')?invoice:
        url.startsWith('/payments/')?{success:true,invoice:{...invoice,paymentId:55,paymentStatus:'Đã thanh toán',paymentMethod:'Tiền mặt',actualCheckoutAt:invoice.previewedAt}}:[];
    return e;
}
(async()=>{
    let e=checkoutEnv();
    assert.equal(e.context.stayTimeLabel('2031-01-15T03:00:00Z'),'2031-01-15 10:00:00');
    assert.equal(e.context.isValidCheckoutPreview(invoice,7),true);
    assert.equal(e.context.isValidCheckoutPreview({...invoice,roomTotal:250000},7),false);
    assert.equal(e.context.isValidCheckoutPreview({...invoice,overstayTotal:-1},7),false);
    assert.equal(e.context.isValidCheckoutPreview({...invoice,stayRevision:'3'},7),false);
    await e.context.openCheckoutModal(7);
    assert.match(e.el('inv-stay-policy').textContent,/Miễn 30 phút/);
    assert.match(e.el('inv-actual-checkin').textContent,/10:20/);
    assert.match(e.el('inv-overstay-total').textContent,/80.000/);
    console.log('PASS explicit timezone display and reserved/extension/overstay totals reject inconsistent previews');

    e.context.apiPost=async(endpoint,body)=>{e.writes.push({endpoint,body});return {success:true,paymentId:55};};
    e.el('payment-method').value='Tiền mặt';await e.context.confirmCheckout();
    assert.equal(e.writes.length,1);assert.equal(e.writes[0].body.expectedGrandTotal,410000);
    assert.equal(e.writes[0].body.expectedStayRevision,3);
    assert.equal(e.el('invoice-print-btn').disabled,false);
    console.log('PASS checkout submits the viewed server total and stay revision before reading a frozen official invoice');

    e=checkoutEnv();await e.context.openCheckoutModal(7);
    e.el('extension-end').value='2031-01-15T14:00';
    e.context.apiGet=async url=>url.includes('/extension-preview?')?{success:true,bookingId:7,scheduledEndAt:'2031-01-15T14:00+07:00',extraAmount:80000,extraHours:1,stayRevision:3}:
        url.startsWith('/checkout/preview/')?invoice:[];
    await e.context.previewStayExtension();assert.match(e.el('extension-status').textContent,/80.000/);
    await e.context.confirmStayExtension();assert.equal(e.writes.length,0);
    e.el('extension-accepted').checked=true;await e.context.confirmStayExtension();assert.equal(e.writes.length,0);
    e.el('extension-reason').value='Khách muốn ở thêm một giờ';await e.context.confirmStayExtension();
    assert.equal(e.writes.length,1);assert.equal(e.writes[0].endpoint,'/bookings/7/extend');
    assert.equal(e.writes[0].body.reason,'Khách muốn ở thêm một giờ');assert.equal(e.writes[0].body.accepted,true);assert.equal(e.writes[0].body.expectedAmount,80000);
    e.context.resetExtensionQuote();assert.equal(e.el('extension-confirm-btn').disabled,true);
    console.log('PASS extension requires a fresh quote and an explicit guest-acceptance confirmation; edits invalidate the quote');

    e=env('checkin');e.context.vietnamNow=()=> '2031-01-15T13:59:59';
    const night={bookingId:1,status:'Confirmed',billingUnit:'Night',scheduledStartAt:'2031-01-15T14:00+07:00',scheduledEndAt:'2031-01-16T12:00+07:00'};
    assert.match(e.context.checkinReason(night),/Chưa đến/);assert.equal(e.context.checkinGroup(night),'upcoming');
    e.context.vietnamNow=()=> '2031-01-15T14:00:00';assert.equal(e.context.checkinReason(night),'');
    console.log('PASS nightly check-in uses the actual 14:00 timestamp instead of midnight');

    e=env('bookings');vm.runInContext(fs.readFileSync(path.join(root,'booking-calendar.js'),'utf8'),e.context);
    e.context.vietnamNow=()=> '2031-01-15T10:20:00';
    vm.runInContext("hourlyBookingReady=true;hourlyBookingOpen=true;hourlyRooms=[{roomId:1,hourlyPrice:80000}];hourlyCustomers=[{customerId:2}];bookingRows=[]",e.context);
    e.el('hourly-room').value='1';e.el('hourly-customer').value='2';e.el('hourly-now').checked=true;e.el('hourly-duration').value='120';
    e.el('hourly-start').value='2000-01-01T00:00';e.el('hourly-end').value='2000-01-01T02:00';
    const input=e.context.hourlyBookingInput();assert.equal(input.start,'2031-01-15T10:20');assert.equal(input.hours,2);
    await e.context.saveHourlyBooking();assert.equal(e.writes[0].body.startMode,'Now');
    assert.equal(e.writes[0].body.durationMinutes,120);assert.equal(e.writes[0].body.checkinAt,undefined);
    assert.equal(e.writes[0].body.checkoutAt,undefined);
    console.log('PASS receive-now sends duration and leaves the fresh start/end time to the server');
})().catch(error=>{console.error(error);process.exitCode=1;});
