const assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs'),path=require('node:path');
const {env,payload,root}=require('./frontend-test-env.cjs');
function setup(search=''){
    const e=env('explore');e.el('room-search-mode').value='Night';e.context.window.location.search=search;e.context.window.history={replaceState:(_a,_b,url)=>e.url=url};
    vm.runInContext(fs.readFileSync(path.join(root,'guest-room-search.js'),'utf8'),e.context);
    e.context.vietnamToday=offset=>offset?'2031-01-16':'2031-01-15';
    e.context.roomPublicRead=async url=>url.endsWith('/options')?{amenities:{wifi:'Wi-Fi',kitchen:'Khu bếp'}}:[];
    return e;
}
const room={roomId:1,roomCode:'Room 104',roomName:payload,roomType:'Double',price:400000,hourlyPrice:80000,
    facts:{source:'image',verified:false,maxGuests:null,suggestedGuests:2,bedCount:1,bedType:payload,amenities:['wifi'],evidenceNote:payload},
    availability:{available:true,capacityConfirmed:false,message:'Còn phòng'},selection:{scheduledStartAt:'2031-01-15T14:00:00+07:00',scheduledEndAt:'2031-01-16T12:00:00+07:00'},estimatedRoomTotal:400000};
(async()=>{
    const e=setup('?amenities=wifi&propertyId=2');
    e.context.window.location.pathname='/pages/reserve.html';
    await e.context.initRoomSearch(null);
    assert.equal(e.el('room-search-amenity').value,'wifi');
    assert.equal(e.el('room-search-guests').value,'2');
    e.el('explore-property').value='';e.el('explore-sort').value='code';
    e.el('room-search-guests').value='2';
    let params=e.context.roomSearchParams();assert.equal(params.get('includeSuggestions'),'true');assert.equal(params.get('guests'),'2');
    e.el('room-search-mode').value='Hour';e.el('room-search-start').value='2031-01-15T10:00';e.el('room-search-end').value='2031-01-15T12:00';
    assert.equal(e.context.roomSearchParams().get('checkinAt'),'2031-01-15T10:00+07:00');
    e.el('room-search-now').checked=true;params=e.context.roomSearchParams();assert.equal(params.get('startMode'),'Now');assert.equal(params.has('checkinAt'),false);
    e.el('room-search-guests').value='2.5';assert.throws(()=>e.context.roomSearchParams(),/Số khách/);e.el('room-search-guests').value='2';
    e.el('room-search-min').value='500';e.el('room-search-max').value='100';assert.throws(()=>e.context.roomSearchParams(),/Ngân sách/);e.el('room-search-min').value='';e.el('room-search-max').value='';
    let requests=[];e.context.roomPublicRead=url=>new Promise(resolve=>requests.push({url,resolve}));
    e.el('explore-search').value=room.roomCode+' '+room.roomName;
    const first=e.context.submitRoomSearch(),second=e.context.submitRoomSearch();
    assert.equal(requests.length,2);assert.ok(requests.every(r=>r.url.startsWith('/api/public/rooms/search?')));
    assert.equal(new URLSearchParams(requests[1].url.split('?')[1]).get('q'),room.roomCode+' '+room.roomName);
    requests[1].resolve({success:true,rooms:[room],offset:0,hasMore:true,totalMatches:25,checkedAt:'2031-01-15T10:00:00+07:00'});await second;
    requests[0].resolve({success:true,rooms:[],offset:0,hasMore:false,totalMatches:0,checkedAt:'2031-01-15T10:00:00+07:00'});await first;
    assert.match(e.el('explore-grid').textContent,/Gợi ý 2 khách/);assert.equal(e.el('room-search-next').hidden,false);
    assert.equal(e.context.roomSearchCount(1),'1 / 25 phòng phù hợp lịch');
    assert.match(e.context.roomSearchLink(room),/^reserve\.html\?/);
    assert.match(e.url,/^reserve\.html\?/);
    assert.match(e.context.roomSearchLink(room),/startMode=Now/);assert.match(e.context.roomSearchLink(room),/room=1/);assert.match(e.context.roomSearchLink(room),/search=1/);assert.match(e.url,/search=1/);
    assert.equal(e.context.pwned,undefined);
    e.context.roomSearchChanged();assert.match(e.el('explore-grid').textContent,/Lựa chọn đã thay đổi/);assert.equal(e.el('room-search-next').hidden,true);
    e.context.roomPublicRead=async()=>{throw Error('Mất kết nối');};await e.context.submitRoomSearch();assert.match(e.el('room-search-status').textContent,/Mất kết nối/);assert.doesNotMatch(e.el('explore-grid').textContent,/Tạm tính cả kỳ/);
    const d=setup();await d.context.initRoomSearch(room);d.el('room-search-mode').value='Night';
    d.context.roomPublicRead=async()=>({success:true,room});await d.context.submitRoomSearch();
    assert.match(d.el('explore-detail-estimate').textContent,/400.000/);assert.match(d.el('explore-detail-availability').textContent,/chưa được xác nhận/);
    d.context.roomPublicRead=async()=>{throw Error('offline');};await d.context.submitRoomSearch();assert.equal(d.el('explore-detail-estimate').textContent,'');
    d.context.renderExploreDetail({...room,acceptingGuests:false});assert.match(d.el('explore-detail-availability').textContent,/tạm ngừng/);
    const card=vm.runInContext("RoomPhotos.create({roomCode:'Room 104'})",d.context),onError=card.children[0].events.error;
    onError();assert.match(card.children[0].src,/rooms\/room-104\.webp$/);assert.equal(card.children[1].hidden,true);
    onError();assert.match(card.textContent,/chưa tải được/);assert.equal(card.children[1].hidden,false);
    const gallery=vm.runInContext("RoomPhotos.create({roomCode:'Room 103'},{gallery:true})",d.context);
    const angle=gallery.children[1].children[1];angle.events.click();assert.match(gallery.children[0].children[0].src,/-angle-1.webp$/);assert.equal(angle.getAttribute('aria-pressed'),'true');
    const featured=gallery.children[0].children[0];featured.events.error();assert.match(featured.src,/rooms\/room-103\.webp$/);
    assert.equal(gallery.querySelector('.room-photo-choices'),null);
    console.log('PASS public search parameters, suggestion disclosure, stale responses, filter invalidation, context links, detail failures and image fallback');
})().catch(error=>{console.error(error);process.exitCode=1;});
