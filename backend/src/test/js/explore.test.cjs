// NOTE KIỂM THỬ: Kiểm tra tìm/lọc/sắp xếp phòng công khai, ảnh thay thế, chi tiết phòng và chuyển lựa chọn sang đặt phòng.
// Code chạy bằng Node trong môi trường giả để kiểm tra frontend; các assert so kết quả thực tế với kết quả mong đợi.
const assert=require('node:assert/strict'),vm=require('node:vm');
const {env,payload}=require('./frontend-test-env.cjs');
const e=env('explore');
const rows=[{roomId:1,roomCode:'P2',roomName:payload,roomType:'Single',price:400000,hourlyPrice:80000,description:payload},
    {roomId:2,roomCode:'P1',roomName:'Family room',roomType:'Family',price:600000,hourlyPrice:null,description:null}];
assert.equal(e.context.filterExploreRooms(rows,'p2','','code')[0].roomId,1);
assert.equal(e.context.filterExploreRooms(rows,'p1 family','','code')[0].roomId,2);
assert.equal(e.context.filterExploreRooms(rows,'','Family','code')[0].roomId,2);
assert.deepEqual(Array.from(e.context.filterExploreRooms(rows,'','','price-up'),r=>r.roomId),[1,2]);
assert.deepEqual(rows.map(r=>r.roomId),[1,2]);
e.el('explore-type').value='';e.el('explore-search').value='';e.el('explore-sort').value='code';
vm.runInContext('exploreRooms='+JSON.stringify(rows),e.context);
e.context.renderExploreRooms();
assert.equal(e.el('explore-grid').children.length,2);
assert.equal(e.context.pwned,undefined);
e.context.renderExploreDetail(rows[0]);
assert.equal(e.el('explore-room-title').textContent,payload);
assert.equal(e.el('explore-room-description').textContent,payload);
assert.equal(e.el('explore-book-link').href,'reserve.html?room=1');
e.context.renderExploreDetail(rows[1]);
assert.equal(e.el('explore-hour-price').textContent,'Chưa có giá theo giờ');
e.el('explore-search').value='missing';e.context.renderExploreRooms();
assert.match(e.el('explore-grid').textContent,/Không tìm thấy/);
console.log('PASS public room search, filters, sorting, complete details, safe rendering, missing photos/prices and booking handoff');
const poster=vm.runInContext("RoomPhotos.create({roomCode:'Room 401'},{gallery:true})",e.context);
assert.equal(poster.children[0].children[0].src,'../css/images/rooms/scenes/401-384.webp');
assert.match(poster.children[0].children[0].srcset,/401-768.webp 768w/);
assert.equal(poster.children[1].children.length,5);
assert.equal(vm.runInContext("RoomPhotos.lookup({roomCode:'Room 408'})",e.context),null);
for(const code of ['P401','DEMO-P401','Room 401'])assert.equal(vm.runInContext('RoomPhotos.lookup('+JSON.stringify({roomCode:code})+').number',e.context),'401');
console.log('PASS canonical Room codes retain the matching responsive room images, gallery and unknown-room placeholder');
e.context.renderExploreDetail({...rows[0],propertyId:1,propertyName:'Cơ sở 1',propertyAddress:'123 Đường Hoa Mai, TP. Hồ Chí Minh'});
assert.equal(e.el('explore-room-property').textContent,'Cơ sở 1 · 123 Đường Hoa Mai, TP. Hồ Chí Minh');
assert.equal(e.el('explore-room-property').hidden,false);


const catalog = Array.from({length: 53}, (_, id) => ({...rows[0], roomCode: 'P'+id, roomName: 'Phòng '+id}));
e.el('explore-search').value = '';
vm.runInContext('exploreRooms='+JSON.stringify(catalog), e.context);
e.context.renderExploreRooms();
const grid = e.el('explore-grid'), firstCard = grid.children[0];
assert.equal(grid.children.length, 24);
assert.equal(e.el('explore-more').hidden, false);
e.context.renderExploreRooms(true);
assert.equal(grid.children.length, 48);
assert.equal(grid.children[0], firstCard);
e.context.renderExploreRooms(true);
assert.equal(grid.children.length, 53);
assert.equal(e.el('explore-more').hidden, true);
e.el('explore-search').value = 'P52';
e.context.renderExploreRooms();
assert.equal(grid.children.length, 1);
assert.match(grid.textContent, /Phòng 52/);
