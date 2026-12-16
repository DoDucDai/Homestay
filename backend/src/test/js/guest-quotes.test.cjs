const assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs'),path=require('node:path');
const {env,payload,root}=require('./frontend-test-env.cjs');
function setup(){
    const e=env('explore');e.context.window.location.search='?room=1';e.context.window.history={replaceState:(_a,_b,url)=>e.url=url};
    vm.runInContext(fs.readFileSync(path.join(root,'guest-room-search.js'),'utf8'),e.context);
    vm.runInContext(fs.readFileSync(path.join(root,'guest-quotes.js'),'utf8'),e.context);
    vm.runInContext("roomSearchState.detail={roomId:1}",e.context);
    e.el('room-search-mode').value='Night';e.el('room-search-checkin-date').value='2031-01-15';e.el('room-search-checkout-date').value='2031-01-16';e.el('room-search-guests').value='2';
    e.context.checkLogin=async()=>({role:'customer'});return e;
}
const quote={quoteId:'a1234567-abcd-1234-abcd-123456789012',version:1,state:'Open',expiresAt:'2031-01-15T10:10:00Z',grandTotal:350000,roomTotal:250000,serviceTotal:100000,additionalFees:0,
    includeSuggestions:true,room:{roomId:1,roomName:payload,roomCode:'Q1',propertyName:'Hanoi',facts:{verified:false}},guests:2,
    selection:{billingUnit:'Hour',startMode:'Scheduled',scheduledStartAt:'2031-01-15T13:00+07:00',scheduledEndAt:'2031-01-15T15:00+07:00'},
    lineItems:[{label:payload,quantity:1,unitPrice:250000,total:250000},{label:'Breakfast',quantity:2,unitPrice:50000,total:100000}],stayPolicy:{nightCheckin:'14:00',nightCheckout:'12:00',graceMinutes:30},terms:{version:'v1',inventory:'Chưa giữ chỗ',deposit:'Chưa thu tiền'}};
(async()=>{
    const e=setup();let pending=[],calls=[];
    e.context.apiPost=(endpoint,body)=>{calls.push({endpoint,body});return new Promise((resolve,reject)=>pending.push({resolve,reject}));};
    const creating=e.context.createGuestQuote();await Promise.resolve();await e.context.createGuestQuote();
    assert.equal(calls.length,1);assert.equal(calls[0].endpoint,'/guest/quotes');assert.equal(calls[0].body.guests,2);assert.equal(calls[0].body.grandTotal,undefined);assert.equal(calls[0].body.ownerUserId,undefined);assert.equal(e.el('guest-quote-create').disabled,true);
    pending.shift().resolve(quote);await creating;
    assert.equal(e.el('guest-quote-review').disabled,true);assert.match(e.el('guest-quote-content').textContent,/350.000/);assert.match(e.el('guest-quote-content').textContent,/chưa được cơ sở xác nhận/);assert.match(e.url,/quote=/);assert.equal(e.context.pwned,undefined);
    e.el('guest-quote-ack').checked=true;e.context.quoteControls();assert.equal(e.el('guest-quote-review').disabled,false);
    const reviewing=e.context.reviewGuestQuote();await e.context.reviewGuestQuote();assert.equal(calls.length,2);assert.equal(calls[1].body.expectedVersion,1);
    pending.shift().reject(Object.assign(Error('Giá đã thay đổi'),{code:'QUOTE_CHANGED',replacementQuote:{...quote,version:2,grandTotal:380000}}));await reviewing;
    assert.match(e.el('guest-quote-content').textContent,/380.000/);assert.equal(e.el('guest-quote-ack').checked,false);assert.equal(e.el('guest-quote-review').disabled,true);assert.match(e.el('guest-quote-status').textContent,/đánh dấu lại/);
    e.el('guest-quote-ack').checked=true;
    const unchanged=e.context.reviewGuestQuote();
    pending.shift().resolve({...quote,version:2,grandTotal:380000,message:'Giá còn phù hợp'});
    await unchanged;
    assert.equal(e.el('guest-quote-ack').checked,true);
    const expired=e.context.reviewGuestQuote();pending.shift().reject(Object.assign(Error('Báo giá hết hạn'),{code:'QUOTE_EXPIRED'}));await expired;assert.equal(e.el('guest-quote-review').disabled,true);
    const stale=e.context.createGuestQuote();await new Promise(resolve=>setImmediate(resolve));e.context.roomSearchChanged();pending.shift().resolve(quote);await stale;
    assert.equal(e.el('guest-quote-panel').hidden,true);assert.equal(e.el('guest-quote-content').textContent,'');assert.doesNotMatch(e.url,/quote=/);
    e.context.apiPost=async()=>{throw Error('Mất mạng');};await e.context.createGuestQuote();assert.match(e.el('guest-quote-status').textContent,/Mất mạng/);assert.equal(e.el('guest-quote-review').disabled,true);
    e.el('room-search-guests').value='';await e.context.createGuestQuote();assert.match(e.el('guest-quote-status').textContent,/Nhập số khách/);
    e.el('room-search-mode').value='Hour';e.el('room-search-guests').value='2';e.el('room-search-start').value='2031-01-15T13:00';e.el('room-search-end').value='2031-01-15T15:00';
    e.context.apiGet=async()=>quote;await e.context.restoreGuestQuote(quote.quoteId);assert.match(e.el('guest-quote-content').textContent,/350.000/);assert.equal(e.el('guest-quote-ack').checked,false);
    e.el('room-search-guests').value='3';await e.context.restoreGuestQuote(quote.quoteId);assert.match(e.el('guest-quote-status').textContent,/khác báo giá/);
    e.el('room-search-guests').value='2';e.context.apiGet=async()=>({...quote,state:'Reserved',bookingId:11,lineItems:[...quote.lineItems,{kind:'service',serviceId:99,label:'Dịch vụ đã ngừng',quantity:1,unitPrice:0,total:0,serviceAt:'2031-01-15T14:00+07:00'}]});
    await e.context.restoreGuestQuote(quote.quoteId);assert.match(e.el('guest-quote-content').textContent,/Dịch vụ đã ngừng/);assert.match(e.url,/quote=/);assert.equal(e.el('guest-quote-review').disabled,true);
    e.context.showGuestQuote({...quote,state:'Expired',expiresAt:'2000-01-01T00:00:00Z'});e.el('guest-quote-ack').checked=true;e.context.quoteControls();assert.equal(e.el('guest-quote-review').disabled,true);
    await assert.rejects(e.context.responseJson({ok:false,status:409,json:async()=>({message:'Changed',code:'QUOTE_CHANGED',replacementQuote:quote})}),error=>error.replacementQuote.quoteId===quote.quoteId);
    assert.ok(calls.every(call=>call.endpoint.startsWith('/guest/quotes')));
    console.log('PASS quote display, server request fields, acknowledgement reset, expiry, conflicts, double click, stale responses, network error, reload and safe text');

    const booking=setup();
    const browser=booking.context.window;
    const origin='http://localhost:8080';
    const service={serviceId:7,quantity:2,serviceAt:'2031-01-15T18:00+07:00'};
    let redirect;
    browser.location={origin,pathname:'/pages/reserve.html',search:'?room=1&from=alternative',hash:'',replace:url=>{redirect=url;}};
    browser.history={replaceState:(_state,_title,path)=>Object.assign(browser.location,{search:new URL(path,origin+'/pages/').search})};
    booking.context.URL=URL;
    booking.context.checkLogin=async()=>null;
    vm.runInContext(fs.readFileSync(path.join(root,'guest-service-picker.js'),'utf8'),booking.context);
    booking.context.apiGetPublicServices=async()=>[{
        serviceId:7,serviceName:'Trà',unit:'use',unitLabel:'lần',maxQuantity:5,
        weekdays:[1,2,3,4,5,6,7],opensAt:'08:00',closesAt:'22:00',unitPrice:50000
    }];
    await booking.context.initExploreServicePicker();
    const picker=vm.runInContext('exploreServicePicker',booking.context);
    picker.restore([{...service,kind:'service'}]);
    await booking.context.createGuestQuote();
    assert.equal(booking.writes.length,0);
    const next=new URL(redirect,origin+'/pages/').searchParams.get('next');
    browser.location={origin,href:origin+'/pages/login.html',pathname:'/pages/login.html',search:'?next='+encodeURIComponent(next)};
    const getElement=booking.context.document.getElementById;
    booking.context.document.getElementById=id=>id==='login-form'?null:getElement(id);
    vm.runInContext(fs.readFileSync(path.join(root,'auth.js'),'utf8'),booking.context);
    const destination=new URL(booking.context.loginDestination({role:'customer'}),origin);
    assert.equal(destination.pathname,'/pages/reserve.html');
    for(const [key,value] of Object.entries({room:'1',checkinDate:'2031-01-15',checkoutDate:'2031-01-16',guests:'2',search:'1',from:'alternative'})){
        assert.equal(destination.searchParams.get(key),value);
    }
    const catalog=booking.context.apiGetPublicServices;
    booking.context.apiGetPublicServices=async()=>{throw Error('Offline');};
    await picker.load();
    assert.equal(booking.context.restoreReservationServices(destination.searchParams),false);
    assert.throws(()=>picker.requests(),/kiểm tra lại dịch vụ/);
    assert.ok(booking.context.sessionStorage.getItem('homestay-reservation-services'));
    booking.context.apiGetPublicServices=async()=>[];
    await picker.load();
    assert.equal(booking.el('guest-service-restore').hidden,false);
    assert.throws(()=>picker.requests(),/kiểm tra lại dịch vụ/);
    booking.context.apiGetPublicServices=catalog;
    await picker.load();
    assert.equal(booking.el('guest-service-restore').hidden,true);
    assert.deepEqual(JSON.parse(JSON.stringify(picker.requests())),[service]);
    assert.equal(booking.context.restoreReservationServices(destination.searchParams),false);
    browser.location={...browser.location,pathname:destination.pathname,search:destination.search};
    booking.context.checkLogin=async()=>({role:'customer'});
    booking.context.apiPost=async (endpoint,body)=>{
        assert.equal(endpoint,'/guest/quotes?from=alternative');
        assert.equal(body.from,undefined);
        assert.equal(body.checkinDate,'2031-01-15');
        assert.deepEqual(JSON.parse(JSON.stringify(body.services)),[service]);
        return {...quote,selection:{billingUnit:'Night',scheduledStartAt:'2031-01-15T14:00+07:00',scheduledEndAt:'2031-01-16T11:00+07:00'}};
    };
    await booking.context.createGuestQuote();
    assert.match(booking.el('guest-quote-content').textContent,/350.000/);
    console.log('PASS booking login preserves the selected room, dates, guest count and services');
})().catch(error=>{console.error(error);process.exitCode=1;});
