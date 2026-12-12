const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm');
const {env,root,payload}=require('./frontend-test-env.cjs');

function setup(){
    const e=env('explore'),c=e.context;
    c.URL=URL;
    c.window.location.href='https://test.invalid/pages/explore.html';
    c.window.history={replaceState(_a,_b,url){c.window.location.href=url.href;}};
    c.successToast=()=>{};
    for(const file of ['room-reviews','room-choices']){
        vm.runInContext(fs.readFileSync(path.join(root,file+'.js'),'utf8'),c);
    }
    c.roomSearchParams=()=>new URLSearchParams('billingUnit=Night&guests=2&checkinDate=2031-05-02&checkoutDate=2031-05-03&propertyId=4');
    c.roomAmenityLabel=key=>key==='wifi'?'Wi-Fi':key;
    c.stayTimeLabel=String;
    e.el('compare-panel').scrollIntoView=()=>{};
    return {...e,reviews:vm.runInContext('RoomReviews',c),choices:vm.runInContext('RoomChoices',c)};
}
const room=id=>({roomId:id,roomName:'Studio '+id,roomCode:'S'+id,propertyName:'Cơ sở '+id});
const tick=()=>new Promise(resolve=>setImmediate(resolve));
const click=button=>button.events.click();
const submit=form=>form.onsubmit({preventDefault(){}});

test('Only a real address produces an encoded Maps link; review text stays plain',()=>{
    const {reviews}=setup();
    assert.equal(reviews.directions('  '),null);
    const address='Số 2, ngõ 3 & 4 #Hà Nội';
    const link=reviews.directions(address);
    assert.equal(new URL(link.href).searchParams.get('destination'),address);
    assert.equal(new URL(link.href).hostname,'www.google.com');
    assert.match(link.rel,/noopener/);
    assert.equal(reviews.score({reviewCount:0}).textContent,'Chưa có đánh giá');
    assert.match(reviews.score({reviewCount:2,averageRating:4.5}).textContent,/4,5/);
    assert.ok(reviews.content({rating:4,comment:payload,reply:payload}).textContent.includes(payload));
});

test('Review requires stars and text, prevents duplicate submission and shows the saved review',async()=>{
    const {reviews,writes,context}=setup();
    context.apiGet=async()=>({rating:null});
    const root=reviews.guest(17);
    await tick();
    await click(root.querySelector('button'));
    const form=root.querySelector('form');
    const stars=form.querySelectorAll('button');
    await submit(form);
    assert.ok(stars[0].focused);
    click(stars[4]);
    await submit(form);
    const comment=form.querySelector('textarea');
    assert.equal(comment.focused,true);
    assert.equal(writes.length,0);
    comment.value='  Dịch vụ tốt  ';
    context.apiPost=async(endpoint,body)=>{writes.push({endpoint,body});return body;};
    await Promise.all([submit(form),submit(form)]);
    assert.equal(writes.length,1);
    assert.equal(writes[0].endpoint,'/guest/bookings/17/review');
    assert.equal(writes[0].body.rating,5);
    assert.equal(writes[0].body.comment,'Dịch vụ tốt');
    assert.match(root.textContent,/Đánh giá của bạn/);
    assert.equal(root.querySelector('form'),null);
});

test('Favorites return to the chosen room after login and ignore a forged or stale intent',async()=>{
    const {choices,context,el,writes}=setup();
    context.roomSearchLink=r=>'reserve.html?room='+r.roomId;
    context.roomSearchParams=()=>new URLSearchParams('billingUnit=Night&guests=3&checkinDate=2031-05-02&checkoutDate=2031-05-03');
    await choices.init(null);
    await click(choices.controls(room(7)).querySelector('button'));
    const login=new URL(context.window.location.href,'https://test.invalid/pages/explore.html');
    const next=new URL(login.searchParams.get('next'),login);
    assert.equal(next.pathname,'/pages/reserve.html');
    assert.equal(next.searchParams.get('guests'),'3');
    assert.equal(next.searchParams.get('room'),'7');
    context.window.location.href=next.href;
    context.roomPublicRead=async()=>room(7);
    choices.bind();
    await choices.init({role:'customer'});
    assert.equal(writes[0].endpoint,'/guest/favorites/7');
    assert.equal(el('favorite-count').textContent,'1');
    await click(el('favorite-list').querySelector('button'));
    assert.equal(writes.length,2);
    assert.equal(el('favorite-count').textContent,'0');
    context.window.location.href=next.href;
    choices.bind();
    await choices.init({role:'customer'});
    assert.equal(writes.length,2);
});

test('Compare applies one schedule across properties, caps selection and ignores a late response',async()=>{
    const {choices,context,el}=setup();
    choices.bind();
    const calls=[];
    context.roomPublicRead=path=>new Promise(resolve=>calls.push({path,resolve}));
    let update;
    context.setTimeout=fn=>{update=fn;return 1;};
    for(const id of [2,5,7,9])click(choices.controls(room(id)).querySelectorAll('button')[1]);
    assert.equal(el('compare-selection').children.length,3);
    el('compare-open').onclick();
    const query=new URL(calls[0].path,'https://test.invalid').searchParams;
    assert.equal(query.get('rooms'),'2,5,7');
    assert.equal(query.get('guests'),'2');
    assert.equal(query.has('propertyId'),false);
    context.roomSearchParams=()=>new URLSearchParams('billingUnit=Hour&guests=3&startMode=Now&durationMinutes=120');
    choices.changed();update();
    assert.match(calls[1].path,/durationMinutes=120/);
    const rows=[2,5,7].map(id=>({...room(id),estimatedRoomTotal:450000,selection:{},availability:{available:id!==7,message:'Đã kín'},
        facts:{verified:id!==5,amenities:['wifi'],maxGuests:4}}));
    calls[1].resolve({rooms:rows,guests:3,checkedAt:'12:00'});
    await tick();
    const table=el('compare-result').textContent;
    assert.match(table,/450.000/);
    assert.match(table,/Đã kín/);
    assert.match(table,/Wi-Fi/);
    assert.match(table,/Chưa xác nhận/);
    calls[0].resolve({rooms:[],guests:2,checkedAt:'11:00'});
    await tick();
    assert.equal(el('compare-result').textContent,table);
    assert.match(el('compare-status').textContent,/3 khách/);
    click(el('compare-selection').children[0]);
    click(el('compare-selection').children[0]);
    assert.equal(el('compare-panel').hidden,true);
});

test('A hidden review remains visible to the owner and cannot be submitted twice',async()=>{
    const {reviews,context}=setup();
    context.apiGet=async()=>({rating:3,visible:false,comment:'Ổn'});
    const root=reviews.guest(18);
    await tick();
    assert.match(root.textContent,/được ẩn/);
    assert.equal(root.querySelector('form'),null);
});

test('Admin must give a reason for hiding and sends the right revision',async()=>{
    const {context,el,events,writes}=setup();
    vm.runInContext(fs.readFileSync(path.join(root,'review-admin.js'),'utf8'),context);
    el('reviews-filter').value='all';
    context.apiGet=async()=>[{reviewId:25,rating:3,comment:payload,visible:true,revision:4,roomCode:'SKY',roomName:'Studio',propertyName:'Cơ sở'}];
    await events.DOMContentLoaded();
    const article=el('reviews-list').children[0];
    article.replaceWith=node=>el('reviews-list').replaceChildren(node);
    click(article.querySelectorAll('button')[1]);
    const form=article.querySelector('form');
    await submit(form);
    assert.equal(writes.length,0);
    form.querySelector('textarea').value='Sai nội dung';
    await submit(form);
    assert.equal(writes[0].endpoint,'/admin/reviews/25/visibility');
    assert.equal(writes[0].body.revision,4);
    assert.equal(writes[0].body.visible,false);
    assert.equal(writes[0].body.reason,'Sai nội dung');
    assert.match(el('reviews-list').textContent,/Đã ẩn/);
});
