// NOTE KIỂM THỬ: Kiểm tra lịch lưu trú theo giờ Việt Nam, lọc phòng/booking và dữ liệu cũ khi tải lại thất bại.
// Code chạy bằng Node trong môi trường giả để kiểm tra frontend; các assert so kết quả thực tế với kết quả mong đợi.
const {env,root,payload}=require('./frontend-test-env.cjs');
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm'),assert=require('node:assert/strict');
function setup(){
    const e=env('bookings');
    vm.runInContext(fs.readFileSync(path.join(root,'booking-calendar.js'),'utf8'),e.context);
    vm.runInContext("calendarStart='2026-10-31';calendarMode='days'",e.context);
    e.context.vietnamToday=()=> '2026-10-31';e.context.vietnamNow=()=> '2026-10-31T14:00:00';
    return e;
}
async function run(){
    let e=setup(),c=e.context;
    assert.equal(c.calendarDateAdd('2026-10-31',1),'2026-11-01');
    assert.equal(c.calendarDateAdd('2026-12-31',1),'2027-01-01');
    const hourly={roomId:1,bookingId:1,status:'CheckedIn',billingUnit:'Hour',checkinDate:'2026-10-31',checkoutDate:'2026-11-01',checkinAt:'2026-10-31T10:00:00',checkoutAt:'2026-10-31T15:00:00'};
    assert.equal(c.calendarBookingDate(hourly,'checkout'),'2026-10-31');
    assert.equal(c.calendarAttentionMatches(hourly,'departures'),true);
    const [a,z]=c.calendarBounds(hourly);assert.equal(z-a,5*3600000);assert.equal(a,Date.parse('2026-10-31T03:00:00Z'));
    console.log('PASS Vietnam dates cross month/year correctly; hourly departure uses actual timestamp, not legacy DATE envelope');

    vm.runInContext(`calendarRooms=[{roomId:1,roomCode:'P1',roomName:'Single',roomType:'Single',status:'Trống'},{roomId:2,roomCode:'P2',roomName:'VIP',roomType:'VIP',status:'Bảo trì'}];bookingRows=[{bookingId:10,roomId:1,customerName:'Nguyễn An',phone:'0901234567',reference:'HS-10',status:'Confirmed',checkinDate:'2026-11-01',checkoutDate:'2026-11-02'},{bookingId:100,roomId:1,customerName:'Hoàng Bình',status:'Confirmed',checkinDate:'2026-11-02',checkoutDate:'2026-11-03'}];`,c);
    e.el('booking-search').value='nguyễn';assert.equal(c.calendarVisibleRooms().length,1);
    let exported;
    c.downloadCsv=(_name,_columns,rows)=>{exported=Array.from(rows,row=>row.bookingId);};
    for(const query of ['BK10','10','HS-10','nguyễn']){
        e.el('booking-search').value=query;
        const [room]=c.calendarVisibleRooms();
        assert.equal(room.roomId,1);assert.deepEqual(Array.from(c.calendarRowsForRoom(room),row=>row.bookingId),[10]);
        c.exportCalendar();assert.deepEqual(exported,[10]);
    }
    e.el('booking-search').value='P1';c.exportCalendar();assert.deepEqual(exported,[10,100]);
    e.el('booking-search').value='';vm.runInContext("calendarType='VIP'",c);assert.equal(c.calendarVisibleRooms()[0].roomId,2);
    console.log('PASS room and guest/booking search combine with room-type filters against actual inventory');

    vm.runInContext(`hourlyBookingReady=true;hourlyRooms=[{roomId:1,hourlyPrice:80000,graceMinutes:0,cleaningMinutes:30}];hourlyCustomers=[{customerId:3}];bookingRows=[];`,c);
    e.el('hourly-room').value='1';e.el('hourly-customer').value='3';e.el('hourly-start').value='2026-10-31T15:00';e.el('hourly-end').value='2026-10-31T16:01';
    assert.equal(c.hourlyBookingInput().hours,2);assert.equal(c.hourlyBookingInput().total,160000);
    vm.runInContext(`bookingRows=[{roomId:1,status:'Confirmed',billingUnit:'Hour',checkinAt:'2026-10-31T16:00',checkoutAt:'2026-10-31T17:00'}]`,c);
    assert.throws(()=>c.hourlyBookingInput(),/đã có lượt đặt/);
    e.el('hourly-end').value='2026-10-31T16:00';assert.throws(()=>c.hourlyBookingInput(),/đã có lượt đặt/);
    vm.runInContext("bookingRows[0].checkinAt='2026-10-31T16:29';bookingRows[0].checkoutAt='2026-10-31T17:00'",c);
    assert.throws(()=>c.hourlyBookingInput(),/đã có lượt đặt/);
    for(const minute of ['30','31']){
        vm.runInContext("bookingRows[0].checkinAt='2026-10-31T16:"+minute+"'",c);
        assert.equal(c.hourlyBookingInput().hours,1);
    }
    vm.runInContext("bookingRows[0].stayPolicy={graceMinutes:0,cleaningMinutes:30}",c);
    e.el('hourly-end').value='2026-10-31T19:00';e.el('hourly-start').value='2026-10-31T17:29';
    assert.throws(()=>c.hourlyBookingInput(),/đã có lượt đặt/);
    e.el('hourly-start').value='2026-10-31T17:30';assert.equal(c.hourlyBookingInput().hours,2);
    e.el('hourly-start').value='2026-10-31T13:59';assert.throws(()=>c.hourlyBookingInput(),/quá khứ/);
    console.log('PASS hourly estimate rounds up and checks the real 30-minute buffer on both sides of a reservation');

    e=setup();c=e.context;
    vm.runInContext('calendarReady=true; calendarRooms=[{roomId:1}]; bookingRows=[{bookingId:99}];',c);
    c.apiGet=async()=>{throw new Error('offline')};await c.loadCalendarData();
    assert.equal(vm.runInContext('bookingRows[0].bookingId',c),99);assert.equal(e.el('calendar-export').disabled,true);
    assert.match(e.el('calendar-error').textContent,/lần đồng bộ trước/);
    console.log('PASS sync failure retains last known data with explicit warning and disables stale CSV export');

    e=setup();c=e.context;
    c.renderCalendarTypes=c.renderCalendarSummary=c.renderBookingCalendar=()=>{};
    const requests=[];
    c.apiGet=async endpoint=>{
        if(endpoint==='/rooms')return [];
        const params=new URLSearchParams(endpoint.split('?')[1]);requests.push(params);
        return params.has('beforeId')?[{bookingId:1}]:Array.from({length:200},(_,i)=>({bookingId:201-i}));
    };
    await c.loadCalendarData();
    assert.equal(requests[0].get('from'),'2026-10-31');assert.equal(requests[0].get('to'),'2026-11-10');
    assert.equal(requests[0].get('includeActive'),'true');assert.equal(requests[1].get('beforeId'),'2');
    assert.equal(vm.runInContext('bookingRows.length',c),201);
    console.log('PASS calendar requests the visible date range and reads all pages within its scope');

    e=env('bookings');c=e.context;
    c.checkLogin=async()=>({role:'customer'});
    vm.runInContext(fs.readFileSync(path.join(root,'operations-page.js'),'utf8'),c);
    const boardBooking=e.el('operations-bookings'),boardRooms=e.el('operations-rooms');
    let editing=false;
    boardBooking.contains=()=>false;boardRooms.contains=()=>false;
    boardBooking.querySelector=()=>editing?{}:null;boardRooms.querySelector=()=>null;
    let end='2031-01-15T12:00:00+07:00';
    c.apiGet=async()=>({bookings:[{bookingId:1,status:'CheckedIn',scheduledEndAt:end,scheduledStartAt:'2031-01-15T09:00:00+07:00'}],rooms:[]});
    await c.loadOperations();const before=boardBooking.textContent;
    end='2031-01-15T15:00:00+07:00';editing=true;await c.loadOperations('',undefined,true);
    assert.equal(boardBooking.textContent,before);
    editing=false;await c.loadOperations('',undefined,true);
    assert.match(boardBooking.textContent,/15:00/);assert.equal(e.el('operations-status').textContent,'Đã tải công việc.');
    console.log('PASS operations refresh shows a new end time and preserves an open edit form');

    e=env('statistics');c=e.context;
    vm.runInContext(fs.readFileSync(path.join(root,'dashboard.js'),'utf8'),c);
    const data={rooms:[{roomId:1},{roomId:2}],bookings:[
        {roomId:1,status:'CheckedOut',checkinDate:'2026-10-30',checkoutDate:'2026-11-01'},
        {roomId:1,status:'Confirmed',checkinDate:'2026-10-31',checkoutDate:'2026-11-01'},
        {roomId:2,status:'Cancelled',checkinDate:'2026-10-31',checkoutDate:'2026-11-02'},
        {roomId:2,status:'CheckedIn',billingUnit:'Hour',checkinDate:'2026-10-31',checkoutDate:'2026-11-01'}
    ],invoices:[{paidAt:'2026-10-31 12:00:00',grandTotal:550000,roomTotal:500000},{paidAt:'2026-10-29',grandTotal:999999,roomTotal:999999}]};
    const result=c.dashboardPeriodMetrics(data,'2026-10-30','2026-11-01');
    assert.equal(result.revenue,550000);assert.equal(result.roomRevenue,500000);assert.equal(result.occupancy,50);
    assert.equal(result.count,4);assert.equal(result.cancelRate,25);
    console.log('PASS reporting uses actual paid dates, excludes cancelled/hourly occupancy and deduplicates room nights');

    console.log('Calendar/dashboard: 7 groups passed.');
}
run().catch(err=>{console.error(err);process.exitCode=1});
