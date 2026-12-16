// NOTE FRONTEND: Danh mục phòng cho người xem công khai; giá niêm yết không đồng nghĩa phòng còn trống cho ngày đang muốn đặt.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
let exploreRooms=[];
const catalogPageSize = 24;

// NOTE FRONTEND: Tạo ảnh/khung ảnh phòng từ thư viện chung, có ảnh thay thế khi mã chưa có nguồn ảnh.
function explorePhoto(room, gallery=false) {
    const illustration=RoomPhotos.create(room,{gallery});
    if(illustration)return illustration;
    const photo=textNode('div','','explore-photo');
    const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');
    const use=document.createElementNS('http://www.w3.org/2000/svg','use');use.setAttribute('href','../css/icons.svg#bed');svg.append(use);
    photo.append(svg,textNode('strong',room.roomCode),textNode('small','Hình ảnh phòng đang được cập nhật'));
    return photo;
}
// NOTE FRONTEND: Tạo đường dẫn chi tiết bằng ID phòng để trang tải đúng dữ liệu công khai.
function exploreLink(room) {return typeof roomSearchLink==='function'?roomSearchLink(room):roomPickerPage()+'?room='+encodeURIComponent(room.roomId);}
// NOTE FRONTEND: Định dạng tiền niêm yết để hiển thị, không quyết định giá thanh toán.
function exploreMoney(amount) { return Number(amount).toLocaleString('vi-VN')+' ₫'; }
// NOTE FRONTEND: Tạo dòng mô tả một mức giá cho phần trình bày chi tiết.
function exploreRate(label,amount,unit,description='',tone='') {
    const card=textNode('div','','explore-rate-card'+(tone?' '+tone:''));
    const value=textNode('dd','','explore-rate-value');
    value.append(textNode('strong',exploreMoney(amount)),textNode('span',unit,'explore-rate-unit'));
    if(description)value.append(textNode('small',description,'explore-rate-caption'));
    card.append(textNode('dt',label,'explore-rate-label'),value);return card;
}
// NOTE FRONTEND: Diễn giải các ngày áp dụng giá cuối tuần theo cấu hình phòng.
function exploreWeekendLabel(days) {
    const names=['','Thứ Hai','Thứ Ba','Thứ Tư','Thứ Năm','Thứ Sáu','Thứ Bảy','Chủ nhật'];
    return days.map(day=>names[day]).join(' & ');
}
// NOTE FRONTEND: Dựng các dòng giá đêm, cuối tuần, giờ/gói hiện có; không tự suy ra giá còn thiếu.
function renderExploreRates(room) {
    const night=document.getElementById('explore-night-price');night.replaceChildren();
    if(room.nightlyPricing?.weekendPrice) {
        const days=room.nightlyPricing.weekendDays;
        night.append(exploreRate('Ngày thường',room.price,'/ đêm',days.join(',')==='6,7'?'Thứ Hai – thứ Sáu':'Các đêm còn lại','explore-rate-weekday'),
            exploreRate('Cuối tuần',room.nightlyPricing.weekendPrice,'/ đêm',exploreWeekendLabel(days),'explore-rate-weekend'));
    } else night.append(exploreRate('Giá qua đêm',room.price,'/ đêm','','explore-rate-weekday'));
    for(const rate of room.nightlyPricing?.holidayRates||[]){
        const date=value=>value.split('-').reverse().join('/');
        const period=date(rate.startDate)+(rate.endDate===rate.startDate?'':' – '+date(rate.endDate));
        night.append(exploreRate('Ngày lễ',rate.price,'/ đêm',period,'explore-rate-weekend'));
    }
    const hour=document.getElementById('explore-hour-price'),extra=document.getElementById('explore-extra-hour'),rule=document.getElementById('explore-hour-rule');
    hour.replaceChildren();extra.hidden=true;rule.hidden=true;
    if(room.hourlyPackages) {
        for(const [hours,key] of [[2,'twoHours'],[4,'fourHours'],[8,'eightHours']])hour.append(exploreRate(hours+' giờ',room.hourlyPackages[key],'/ gói'));
        extra.replaceChildren(textNode('span','Giờ lẻ ngoài gói'),textNode('strong',exploreMoney(room.hourlyPrice)+' / giờ'));extra.hidden=false;
        rule.textContent='Tối thiểu gói 2 giờ · Làm tròn lên từng giờ. Tự áp dụng gói có tổng tiền thấp nhất.';rule.hidden=false;
    } else if(Number(room.hourlyPrice)>0)hour.append(exploreRate('Giá theo giờ',room.hourlyPrice,'/ giờ'));
    else hour.textContent='Chưa có giá theo giờ';
}
// NOTE FRONTEND: Tạo phần giá rút gọn trên thẻ phòng từ dữ liệu danh mục.
function exploreCardPricing(room) {
    const prices=textNode('div','','explore-card-pricing');
    const checked=room.estimatedRoomTotal!=null;
    const night=Math.min(room.price,room.nightlyPricing?.weekendPrice??room.price,...(room.nightlyPricing?.holidayRates||[]).map(rate=>rate.price));
    const row=textNode('p','','explore-card-rate');
    row.append(textNode('span',checked?'Tạm tính cả kỳ':room.nightlyPricing?'Từ / đêm':'Qua đêm'),
        textNode('strong',exploreMoney(checked?room.estimatedRoomTotal:night)));
    prices.append(row);
    if(!checked&&Number(room.hourlyPrice)>0){
        const hour=room.hourlyPackages?exploreMoney(room.hourlyPackages.twoHours)+' / 2 giờ':exploreMoney(room.hourlyPrice)+' / giờ';
        prices.append(textNode('p','Theo giờ · '+hour,'explore-card-hour'));
    }
    return prices;
}
// NOTE FRONTEND: Kết hợp tìm kiếm, cơ sở, loại và thứ tự giá/mã phòng trên danh sách đã tải.
function filterExploreRooms(rows,search,type,sort,property='') {
    const query=search.trim().toLowerCase();
    return rows.filter(room=>(!property || room.propertyId===Number(property)) && (!type || room.roomType===type) && (!query || [room.roomCode,room.roomName,room.propertyName,room.propertyAddress].join(' ').toLowerCase().includes(query)))
        .sort((a,b)=>sort==='price-up'?Number(a.estimatedRoomTotal??a.price)-Number(b.estimatedRoomTotal??b.price):sort==='price-down'?Number(b.estimatedRoomTotal??b.price)-Number(a.estimatedRoomTotal??a.price):a.roomCode.localeCompare(b.roomCode,'vi',{numeric:true}));
}
// NOTE FRONTEND: Dựng thẻ danh sách theo bộ lọc hiện tại, hiển thị trạng thái không có kết quả rõ ràng.
function renderExploreRooms(appendPage = false) {
    const isSearch = typeof roomSearchState !== 'undefined' && roomSearchState.active;
    const rows = isSearch ? exploreRooms : filterExploreRooms(exploreRooms,
        document.getElementById('explore-search').value, document.getElementById('explore-type').value,
        document.getElementById('explore-sort').value, document.getElementById('explore-property').value);
    const grid = document.getElementById('explore-grid');
    const start = appendPage && !isSearch ? grid.children.length : 0;
    const end = isSearch ? rows.length : Math.min(start + catalogPageSize, rows.length);
    if (!start) grid.replaceChildren();
    document.getElementById('explore-more').hidden = isSearch || end >= rows.length;
    const count = document.getElementById('explore-count');
    count.textContent = !isSearch && end < rows.length ? end+' / '+rows.length+' phòng trong danh mục'
        : typeof roomSearchCount==='function' ? roomSearchCount(rows.length) : rows.length+' phòng trong danh mục';
    if(typeof roomSearchState!=='undefined'&&roomSearchState.busy)return;
    if(!rows.length) {grid.append(textNode('p',typeof roomSearchEmpty==='function'?roomSearchEmpty():'Không tìm thấy phòng phù hợp. Hãy thử từ khóa hoặc loại phòng khác.','explore-empty'));return;}
    for(const room of rows.slice(start, end)) {
        const card=textNode('article','','explore-room-card'),copy=textNode('div','','explore-room-copy');
        const title=textNode('h2',''),name=textNode('a',room.roomName,'explore-room-link');
        name.href=exploreLink(room);title.append(name);
        copy.append(textNode('p',[room.propertyName,room.roomType,room.roomCode].filter(Boolean).join(' · '),'explore-eyebrow'),title);
        copy.append(textNode('p',exploreCapacityLabel(room),'explore-capacity'));
        copy.append(exploreCardPricing(room));
        if(typeof RoomChoices!=='undefined')copy.append(RoomChoices.controls(room));
        card.append(explorePhoto(room),copy);grid.append(card);
    }
}
// NOTE FRONTEND: Điền tên, mô tả, ảnh, giá và cơ sở; nút đặt giữ mã phòng/loại/cơ sở trong URL chuyển tiếp.
function renderExploreDetail(room, {refreshPhoto=true}={}) {
    document.title=room.roomName+' — Homestay';
    document.getElementById('explore-room-title').textContent=room.roomName;
    document.getElementById('explore-room-type').textContent=room.roomType;
    document.getElementById('explore-room-code').textContent='Mã phòng · '+room.roomCode;
    const property=document.getElementById('explore-room-property');
    property.textContent=[room.propertyName,room.propertyAddress].filter(Boolean).join(' · ');property.hidden=!room.propertyName;
    for(const [value,prefix] of [[room.propertyPhone,'tel:'],[room.propertyEmail,'mailto:']]){
        if(!value)continue;
        const link=textNode('a',value);
        link.href=prefix+value;
        property.append(' · ',link);
    }
    document.getElementById('explore-room-description').textContent=room.description||'Thông tin mô tả phòng đang được cập nhật.';
    renderExploreRates(room);
    if(refreshPhoto&&typeof RoomChoices!=='undefined'){
        document.getElementById('detail-choices').replaceChildren(RoomChoices.controls(room,true));
        RoomReviews.published(room);
    }
    if(refreshPhoto)document.getElementById('explore-detail-photo').replaceChildren(explorePhoto(room,true));
    renderExploreFacts(room);
    const link=document.getElementById('explore-book-link');
    const selection=new URLSearchParams(window.location.search);
    selection.set('room',String(room.roomId));
    link.href='reserve.html?'+selection;
    if(room.acceptingGuests===false)document.getElementById('explore-detail-availability').textContent='Phòng đang tạm ngừng nhận khách. Hãy chọn phòng khác.';
}
function exploreCapacityLabel(room) {
    const facts=room.facts||{};
    if(!facts.verified&&facts.demoMaxGuests)return 'Tối đa '+facts.demoMaxGuests+' khách · Dữ liệu mẫu';
    return facts.verified&&facts.maxGuests?'Tối đa '+facts.maxGuests+' khách · Cơ sở xác nhận':facts.suggestedGuests?'Gợi ý '+facts.suggestedGuests+' khách · '+(facts.source==='image'?'Theo ảnh minh họa':'Chưa xác nhận'):'Sức chứa đang được xác nhận';
}
function renderExploreFacts(room) {
    const facts=room.facts||{},target=document.getElementById('explore-room-facts');target.replaceChildren();
    document.getElementById('explore-facts-source').textContent=facts.verified?'Cơ sở đã xác nhận thông tin':facts.source==='image'?'Thông tin từ ảnh minh họa AI · Cần cơ sở xác nhận':'Thông tin chưa được xác nhận đầy đủ';
    for(const [label,value] of [['Số khách',exploreCapacityLabel(room)],['Giường',facts.bedCount?facts.bedCount+' giường · '+(facts.bedType||'Chưa rõ loại'):'Chưa xác định được số/loại giường']]) {
        const line=textNode('div','');line.append(textNode('dt',label),textNode('dd',value));target.append(line);
    }
    const list=document.getElementById('explore-room-amenities');list.replaceChildren();
    for(const code of facts.amenities||[])list.append(textNode('li',typeof roomAmenityLabel==='function'?roomAmenityLabel(code):code));
    if(!(facts.amenities||[]).length)list.append(textNode('li','Tiện nghi chưa được xác nhận.'));
    document.getElementById('explore-facts-note').textContent=facts.evidenceNote||'Liên hệ cơ sở để xác nhận thông tin trước khi đặt.';
    const p=room.stayPolicy;
    document.getElementById('explore-room-policy').textContent=p?'Qua đêm: nhận '+p.nightCheckin+', trả '+p.nightCheckout+'. Miễn '+p.graceMinutes+' phút quá giờ; dọn '+p.cleaningMinutes+' phút. Trả sớm không giảm tiền. Phụ thu xem tại Chính sách.':'Điều kiện lưu trú cần cơ sở xác nhận.';
}
// NOTE FRONTEND: Tải danh sách hoặc một phòng theo query room, kiểm tra ID và phân biệt trạng thái lỗi/chi tiết/danh sách.
async function loadExplore() {
    const id=new URLSearchParams(window.location.search).get('room');
    const loader=document.getElementById('explore-loading');
    const message=document.getElementById('explore-loading-text');
    if(!id)document.getElementById('explore-count').before(loader);
    loader.hidden=false;
    message.textContent=id?'Đang tải thông tin phòng…':'Đang tải danh mục phòng…';
    const slow=setTimeout(()=>{message.textContent='Kết nối đang chậm. Vui lòng chờ thêm một chút…';},4000);
    document.getElementById('explore-error').hidden=true;
    document.getElementById('explore-list-view').hidden=!!id;
    document.getElementById('explore-detail-view').hidden=true;
    try {
        if(id && (!/^[1-9][0-9]*$/.test(id)||!Number.isSafeInteger(Number(id)))) throw new Error('Mã phòng không hợp lệ.');
        const filters = typeof loadRoomSearchFilters === 'function' ? loadRoomSearchFilters() : undefined;
        const data=await readPageJson('/api/public/rooms'+(id?'/'+encodeURIComponent(id):'?view=cards'));
        clearTimeout(slow);
        loader.hidden=true;
        if(id) {
            document.getElementById('room-search-edit').append(document.getElementById('room-search-panel'));
            document.getElementById('room-search-filters').hidden=true;
            renderExploreDetail(data);
            document.getElementById('explore-detail-view').hidden=false;
        }
        else {
            exploreRooms=expectList(data);
            const properties=document.getElementById('explore-property'),saved=new URLSearchParams(window.location.search),chosenProperty=properties.value || saved.get('propertyId') || saved.get('property') || '';
            properties.replaceChildren(selectOption('','Tất cả cơ sở'));
            [...new Map(exploreRooms.filter(r=>r.propertyId).map(r=>[r.propertyId,r.propertyName])).entries()].sort((a,b)=>a[0]-b[0]).forEach(([id,name])=>properties.append(selectOption(String(id),name)));
            properties.value=chosenProperty;
            const select=document.getElementById('explore-type'),selected=select.value;
            select.replaceChildren(selectOption('','Tất cả loại phòng'));
            [...new Set(exploreRooms.map(room=>room.roomType))].sort().forEach(type=>select.append(selectOption(type,type)));
            select.value=selected;renderExploreRooms();
        }
        if(typeof initRoomSearch==='function')await initRoomSearch(id?data:null, filters);
    } catch(error) {
        clearTimeout(slow);
        loader.hidden=true;
        document.getElementById('explore-list-view').hidden=true;
        document.getElementById('explore-detail-view').hidden=true;
        const previous=new URLSearchParams(window.location.search);
        if(previous.get('from')==='rebook'){
            const back=document.getElementById('explore-error-back');
            back.href='reserve.html?'+new URLSearchParams({guests:previous.get('guests')||1,billingUnit:previous.get('billingUnit')||'Night'});
            back.textContent='Tìm phòng khác cho lần ở mới';
        }
        document.getElementById('explore-error-message').textContent=error.message||'Không tải được danh mục phòng.';
        document.getElementById('explore-error').hidden=false;
    }
}
document.addEventListener('DOMContentLoaded',async()=>{
    const picker=roomPickerPage();
    if(picker==='reserve.html'){
        document.body.classList.add('reservation-page');
        document.title='Đặt phòng — Homestay';
        document.getElementById('explore-title').textContent='Đặt phòng';
    }
    for(const id of ['explore-back-link','explore-error-back','guest-quote-recovery'])document.getElementById(id).href=picker;
    for(const id of ['explore-search','explore-property','explore-type','explore-sort'])document.getElementById(id).addEventListener('input',()=>{
        if(id==='explore-property'){
            const selected=document.getElementById(id).value;setSelectedProperty(selected?Number(selected):null);
            const url=new URL(window.location.href);
            for(const key of ['property','propertyId','search','offset'])url.searchParams.delete(key);
            if(selected)url.searchParams.set('propertyId',selected);
            window.history.replaceState(null,'',url);
        }
        if(typeof roomSearchChanged==='function')roomSearchChanged();else renderExploreRooms();
    });
    document.getElementById('explore-more').addEventListener('click',()=>renderExploreRooms(true));
    document.getElementById('explore-retry').addEventListener('click',loadExplore);
    RoomChoices.bind();
    window.addEventListener('pageshow',event=>{if(event.persisted)window.location.reload();});
    void loadExplore();
    const user=await checkLogin();
    renderPublicAccount(document.getElementById('public-account'),user);
    void RoomChoices.init(user);
});
