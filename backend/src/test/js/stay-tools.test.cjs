const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm');
const assert=require('node:assert/strict');
const {env,Element,root,payload}=require('./frontend-test-env.cjs');
const {test}=require('node:test');

function setup(){
    const e=env('stay-tools');
    Object.assign(e.context,{URL,TextEncoder});
    for(const name of ['stay-messages','rewards','inventory','revenue-insights','room-reviews']){
        vm.runInContext(fs.readFileSync(path.join(root,name+'.js'),'utf8'),e.context);
    }
    e.run=code=>vm.runInContext(code,e.context);
    return e;
}
async function open(panel){
    panel.open=true;panel.events.toggle();
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(panel.querySelector('.tools-alert').textContent,'');
    return panel;
}
test('rebook only carries room, billing unit and party size, never private fields or old pricing',()=>{
    const e=setup();
    e.context.booking={roomId:6,billingUnit:'Hour',guests:3,customerId:5,voucherCode:'PRIVATE',amountDue:6000,reference:'HIDDEN',checkinDate:'2031-01-01'};
    const url=new URL(e.run('StayInbox.rebook(booking)'),'https://test.invalid/pages/');
    assert.equal(url.pathname,'/pages/reserve.html');
    assert.deepEqual(Object.fromEntries(url.searchParams),{room:'6',billingUnit:'Hour',guests:'3',from:'rebook'});
    assert.equal(e.writes.length,0);
});
test('Vietnam time, folded UTF-8 lines and no injected calendar components',()=>{
    const e=setup();
    e.context.booking={bookingId:42,roomName:'Phòng nghỉ '.repeat(15),propertyName:'Nhà, A',propertyAddress:'A;B\r\nATTENDEE:private',
        scheduledStartAt:'2031-01-01T14:00:00+07:00',scheduledEndAt:'2031-01-02T12:00:00+07:00'};
    const data=e.run("StayInbox.calendar(booking,'https://stay.test')");
    assert.match(data,/DTSTART:20310101T070000Z/);
    assert.match(data,/DTEND:20310102T050000Z/);
    assert.match(data,/booking=42/);
    assert.ok(!data.includes('\r\nATTENDEE'));
    assert.ok(data.split('\r\n').every(x=>Buffer.byteLength(x)<=75));
});
test('wallet opens lazily, shows negative points and disables exchange',async()=>{
    const e=setup();
    let calls=0;
    e.context.apiPost=async()=>{calls++;return {balance:-4,earned:1,tier:'Thành viên',cost:5,silver:20,gold:40,enabled:true,unitAmount:10000,voucherValue:5000,daysValid:7,history:[]};};
    const panel=e.run('StayRewards.wallet()');
    assert.equal(calls,0);await open(panel);
    assert.equal(calls,1);assert.match(panel.textContent,/Tạm dừng đổi mã/);
    assert.equal(panel.querySelector('button').disabled,true);
});
test('stock overview, alert and asset details use untrusted labels as plain text',async()=>{
    const e=setup();
    e.context.apiGet=async()=>({sites:[{id:1,name:'Hà Nội'}],rooms:[{id:6,site:1,code:'R6'}],
        stock:[{site:1,sku:payload,quantity:4,minimum:4}],assets:[{tag:'T01',label:'TV',roomId:6,conditionLabel:'Tốt'}],journal:[]});
    const panel=await open(e.run('inventorySection()'));
    assert.match(panel.textContent,/Cần bổ sung/);
    assert.match(panel.textContent,/T01/);assert.ok(panel.textContent.includes(payload));assert.equal(e.context.pwned,undefined);
});
test('only the management renderer provides image approval actions',()=>{
    const e=setup();e.context.review={comment:payload,rating:4,images:[{id:10,approved:false,revision:1}]};
    const admin=e.run('RoomReviews.content(review,true)');
    assert.match(admin.textContent,/Duyệt ảnh/);
    assert.equal(admin.querySelector('img').src,'/api/admin/plus/review-images/10');
    const published=e.run('RoomReviews.content(review)');
    assert.equal(published.querySelector('button'),null);
    assert.equal(published.querySelector('img').src,'/api/public/review-images/10');
});
test('reports and CSV agree on refunds, closed dates, forecasts and 24 hourly windows',async()=>{
    const e=setup();
    const report={today:'2031-03-01',net:-10000,sold:7,capacity:14,minutes:90,occupied:[90,...Array(23).fill(0)],
        people:{returningGuests:1,guests:4,stays:5,leadHours:24},
        rooms:[{code:'=SUM(2)',appearances:4,reservations:1}],
        units:[{unit:'Night',confirmed:100000,forecast:230000,error:14,baseline:20,missing:0},
            {unit:'Hour',confirmed:60000,reason:'Chưa đủ lịch sử',missing:2}]};
    const paths=[];
    e.context.apiGet=async path=>{
        if(path==='/admin/properties')return [{propertyId:43,propertyName:'Cơ sở Nam'}];
        paths.push(path);
        return report;
    };
    let csv,file;
    e.context.downloadCsv=(name,cols,rows)=>{file=name;csv=e.context.makeCsv(cols,rows);};
    const original=Element.prototype.checkValidity;
    Element.prototype.checkValidity=()=>true;
    try{
        const panel=await open(e.run('RevenueTools.report()'));
        assert.deepEqual(paths,['/admin/plus/insights?propertyId=43&days=7']);
        assert.match(panel.textContent,/50%/);
        assert.match(panel.textContent,/Sai số 28 ngày 14% · So cùng thứ tuần trước 20%/);
        assert.equal(panel.querySelectorAll('meter').length,24);
        assert.equal(panel.querySelector('meter').value,750);
        await panel.querySelectorAll('button').at(-1).events.click();
        assert.equal(file,'phan-tich-43-2031-03-01-7.csv');
        for(const row of ['"Thu ròng","-10000"','"Tỷ lệ quay lại","25%"','"Công suất qua đêm","50%"',
            '"0h · phút phòng còn lại","750"','"Night dự báo","230000"','"Night sai số cùng thứ tuần trước (%)","20"',
            '"Hour dự báo",""','"Hour lý do chưa dự báo","Chưa đủ lịch sử"','"Hour đơn thiếu giá","2"']){
            assert.ok(csv.includes(row),row);
        }
        assert.ok(csv.includes("'=SUM(2) hiển thị"));
        const period=panel.querySelectorAll('select')[1];
        period.value='30';period.onchange();
        assert.equal(panel.querySelectorAll('button').length,1);
        report.sold=report.capacity=0;report.occupied.fill(0);
        await panel.querySelector('button').events.click();
        assert.match(panel.textContent,/Không mở bán/);
        await panel.querySelectorAll('button').at(-1).events.click();
        assert.equal(file,'phan-tich-43-2031-03-01-30.csv');
        assert.ok(csv.includes('"Công suất qua đêm","Không mở bán"'));
        assert.ok(!csv.includes('NaN'));
    }finally{
        if(original)Element.prototype.checkValidity=original;
        else delete Element.prototype.checkValidity;
    }
});
test('only authorized roles mount stay panels, with no network request before expansion',async()=>{
    for(const [role,area,count,disabled] of [['admin','operations',2],['receptionist','operations',1],
        ['customer','operations',0],['admin','reports',2],['receptionist','reports',0],['customer','reports',0],
        ['customer','wallet',1],['admin','wallet',0],['admin','rules',1],['customer','rules',0],['admin','reports',0,true]]){
        const e=setup(),panel=e.el('stay-panels');
        panel.dataset.panel=area;
        e.context.checkLogin=async()=>({role,upgradeDisabled:disabled});
        let reads=0;
        e.context.apiGet=async()=>{reads++;return [];};
        e.run(fs.readFileSync(path.join(root,'stay-panels.js'),'utf8'));
        await e.events.DOMContentLoaded();
        assert.equal(panel.children.length,count,role+' '+area);
        assert.equal(reads+e.writes.length,0);
    }
});
test('price restore uses the selected night even when approval is outside recent history',async()=>{
    const e=setup();
    e.context.vietnamToday=offset=>offset?'2031-02-01':'2031-01-31';
    e.context.apiGet=async path=>path==='/rooms'?[{roomId:3,roomCode:'R3',roomName:'Phòng'}]:{
        code:'R3',base:475000,sold:0,capacity:5,samples:10,version:'v1',canUndo:true,canApply:false,
        floor:427500,ceiling:522500,reason:'Đã xử lý',history:[{actionName:'Skip',stayDate:'2031-02-02',rate:500000}]
    };
    const panel=await open(e.run('RevenueTools.price()'));
    const room=panel.querySelector('select'),night=panel.querySelector('input');
    room.value='3';
    room.checkValidity=night.checkValidity=()=>true;
    await panel.querySelector('button').events.click();
    assert.equal(panel.querySelector('.tools-alert').textContent,'');
    assert.match(panel.textContent,/Khôi phục giá trước lần duyệt cho đêm 2031-02-01/);
    night.value='2031-02-02';night.oninput();
    assert.doesNotMatch(panel.textContent,/Khôi phục/);
    assert.equal(e.writes.length,0);
});
test('issue list exposes impact preview and avoids staff assignment',async()=>{
    const e=setup();
    e.context.apiGet=async()=>({rooms:[{id:1,site:'HN',code:'R1'}],messages:[{id:7,kind:'Issue',code:'R1',body:'Điều hòa',state:'Open',revision:1}]});
    Object.defineProperty(Element.prototype,'parentElement',{get(){return this.parentNode;},configurable:true});
    try{
        const panel=await open(e.run('StayInbox.operations(true)'));
        assert.match(panel.textContent,/Điều hòa/);
        assert.match(panel.textContent,/Xem đơn có thể bị ảnh hưởng/);
        assert.doesNotMatch(panel.textContent,/Giao việc/);
    }finally{delete Element.prototype.parentElement;}
});
test('every portal references existing local scripts and loads helpers before panels',()=>{
    for(const page of ['guest-bookings','account','operations','statistics','reviews','vouchers','explore']){
        const source=fs.readFileSync(path.join(root,'../pages',page+'.html'),'utf8');
        const scripts=[...source.matchAll(/<script src="\.\.\/js\/([^"]+)"/g)].map(match=>match[1]);
        assert.ok(scripts.includes('stay-tools.js'));
        for(const js of scripts)assert.ok(fs.existsSync(path.join(root,js)),js);
        if(scripts.includes('stay-panels.js')){
            assert.ok(scripts.indexOf('stay-tools.js')<scripts.indexOf('stay-panels.js'));
            assert.equal(source.match(/id="stay-panels"/g).length,1);
        }
    }
});
