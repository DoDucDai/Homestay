const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const {env,payload}=require('./frontend-test-env.cjs');

test('New room displays its own real cover and captions, without borrowing a URL or falling back to AI on error',()=>{
    const {context}=env('explore');
    const photos=vm.runInContext('RoomPhotos',context);
    const room={roomId:80,roomCode:'SKY-A',photos:[
        {source:'property',roomId:12,photoId:20},
        {source:'property',roomId:80,photoId:9,url:'https://example.invalid/not-trusted'},
        {source:'property',roomId:80,photoId:8,caption:payload}
    ]};
    assert.equal(photos.create(room).querySelector('img').src,'/api/public/room-photos/9?thumb=true');
    assert.equal(photos.create({roomId:80,roomCode:'Room 101',coverPhoto:room.photos[1]}).querySelector('img').src,'/api/public/room-photos/9?thumb=true');
    const gallery=photos.create({...room,roomCode:'Room 101'},{gallery:true});
    const main=gallery.querySelector('img');
    assert.equal(main.src,'/api/public/room-photos/9');
    const buttons=gallery.querySelectorAll('button');
    assert.equal(buttons.length,2);
    buttons[1].events.click();
    assert.equal(main.src,'/api/public/room-photos/8');
    assert.equal(gallery.querySelector('figcaption').textContent,payload);
    main.events.error();
    assert.equal(main.hidden,true);
    assert.equal(photos.create({...room,roomId:99}),null);
    assert.match(photos.create({roomCode:'Room 101'}).textContent,/minh họa AI/);
});

test('Photo manager promotes a cover, saves captions with revision and requires confirmation for removal',async()=>{
    const {context,el,writes}=env('room-photo-admin');
    const album={revision:'v1',photos:[1,2,3].map(photoId=>({photoId,caption:''}))};
    context.roomAdmin=()=>true;
    context.apiGet=async()=>album;
    context.apiPut=async(endpoint,body)=>{writes.push({endpoint,body});return {...body,revision:'v2'};};
    context.openRoomPhotos({roomId:90,roomCode:'SKY-A'});
    await new Promise(resolve=>setImmediate(resolve));
    const list=el('album-list');
    list.children[2].querySelector('button').events.click();
    const input=list.querySelector('input');
    input.value='Cửa sổ';input.oninput();
    assert.equal(el('album-files').disabled,true);
    await el('album-save').onclick();
    assert.equal(writes[0].endpoint,'/admin/rooms/90/photos');
    assert.equal(writes[0].body.revision,'v1');
    assert.deepEqual(Array.from(writes[0].body.photos,p=>p.photoId),[3,1,2]);
    assert.equal(writes[0].body.photos[0].caption,'Cửa sổ');
    context.confirm=()=>false;
    await list.children[0].querySelectorAll('button').at(-1).events.click();
    assert.equal(writes.length,1);
});

test('Photo picker rejects oversized and disguised files before decoding',async()=>{
    const {context}=env('room-photo-admin');
    await assert.rejects(context.prepareRoomPhoto({size:5242881}),/5 MB/);
    await assert.rejects(context.prepareRoomPhoto(new Blob(['<svg/>'],{type:'image/png'})),/JPEG/);
});

test('Property form validates input and protects pause against accidental or stale edits',async()=>{
    const {context,el,writes,events}=env('properties');
    context.loadShellProperties=async()=>{};
    context.successToast=()=>{};
    context.apiGet=async()=>[{propertyId:17,revision:2,propertyName:'Cơ sở A',propertyAddress:'Hà Nội',acceptingBookings:true,roomCount:3}];
    const form=el('property-form');
    form.elements=[];
    await events.DOMContentLoaded();
    el('property-add').onclick();
    const submit=()=>form.onsubmit({preventDefault(){}});
    await submit();
    assert.equal(el('property-name').focused,true);
    assert.equal(writes.length,0);
    el('property-list').querySelector('button').events.click();
    el('property-state').value='paused';
    context.confirm=()=>false;
    await submit();
    assert.equal(writes.length,0);
    context.confirm=()=>true;
    await submit();
    assert.equal(writes[0].endpoint,'/admin/properties/17');
    assert.equal(writes[0].body.acceptingBookings,false);
    assert.equal(writes[0].body.revision,2);
});
