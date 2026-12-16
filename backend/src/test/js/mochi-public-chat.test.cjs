const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');
const {env,Element,root}=require('./frontend-test-env.cjs');

(async()=>{
    const e=env('explore');
    e.context.AbortSignal=AbortSignal;
    e.context.ResizeObserver=class {observe(){} disconnect(){}};
    vm.runInContext(fs.readFileSync(path.join(root,'../../ai-rag/web/chat-client.js'),'utf8'),e.context);
    const mochi=e.context.HomestayChat=e.context.window.HomestayChat;
    const filters={billingUnit:'Hour',checkinAt:'2031-01-15T14:00:00+07:00',checkoutAt:'2031-01-15T17:00:00+07:00',guests:'2',maxTotal:'400000',propertyId:'42'};
    assert.equal(mochi.bookingHref({filters:{checkinDate:'2031-01-20',checkoutDate:'2031-01-22'}}),
        'reserve.html?billingUnit=Night&checkinDate=2031-01-20&checkoutDate=2031-01-22&search=1');
    const result=mochi.bookingHref({roomId:7,filters,alternative:true});
    assert.match(result,/^reserve\.html\?/);
    const query=new URLSearchParams(result.split('?')[1]);
    assert.equal(query.get('from'),'alternative');
    assert.equal(query.get('checkinAt'),filters.checkinAt);
    assert.equal(query.get('maxTotal'),'400000');
    assert.equal(query.get('search'),'1');
    assert.equal(query.get('room'),'7');
    assert.match(mochi.bookingHref({filters:{billingUnit:'Hour',startMode:'Now',durationMinutes:'120'}}),/startMode=Now&durationMinutes=120&search=1/);
    const calls=[];
    e.context.fetch=async (url,options)=>{
        calls.push({url,options});
        const data=url==='/api/auth/csrf'?{token:'fixture-token'}:{success:true,answer:'Có phòng theo lịch gần nhất',
            alternatives:[{filters,room:{roomId:7,roomName:'Phòng thử',estimatedRoomTotal:300000,
                selection:{scheduledStartAt:filters.checkinAt,scheduledEndAt:filters.checkoutAt},availability:{capacityConfirmed:false}}}],links:[]};
        return {ok:true,json:async()=>data};
    };
    const host=new Element('div');
    mochi.mount(host,{compact:true});
    const composer=host.querySelector('textarea');
    composer.value='Tìm phòng ngày mai';
    host.querySelector('form').events.submit({preventDefault(){}});
    await new Promise(resolve=>setImmediate(resolve));
    assert.deepEqual(calls.map(call=>call.url),['/api/auth/csrf','/api/assistant/public-chat']);
    assert.equal(calls[1].options.headers['X-CSRF-TOKEN'],'fixture-token');
    const card=host.querySelector('.ai-room');
    assert.match(card.textContent,/300\.000 ₫ cả kỳ/);
    assert.match(card.textContent,/cần cơ sở xác nhận/);
    assert.equal(card.querySelector('a').href,result);
    e.context.fetch=async url=>({ok:true,json:async()=>url==='/api/auth/csrf'?{token:'csrf'}:{
        success:true,answer:'So sánh cùng lịch',filters:{...filters,amenities:'wifi,balcony'},
        rooms:[1,2,3].map(id=>({roomId:id,roomName:'Room 10'+id,estimatedRoomTotal:100000*id,
            reasons:['Tối đa 3 khách'],features:['Wi-Fi','Ban công']}))}});
    composer.value='So sánh phòng';
    host.querySelector('form').events.submit({preventDefault(){}});
    await new Promise(resolve=>setImmediate(resolve));
    const comparison=host.querySelector('.ai-comparison');
    assert.equal(comparison.children.length,3);
    assert.match(comparison.textContent,/Tối đa 3 khách/);
    assert.match(comparison.textContent,/Ban công/);
    const target=new URL(comparison.children[1].querySelector('a').href,'https://example.test/').searchParams;
    assert.equal(target.get('room'),'2');
    assert.equal(target.get('amenities'),'wifi,balcony');
    assert.equal(target.get('guests'),'2');
    assert.equal(target.has('phone'),false);
    console.log('PASS anonymous chat uses CSRF without account lookup and hands verified dates, budget and source to booking');
})().catch(error=>{console.error(error);process.exitCode=1;});
