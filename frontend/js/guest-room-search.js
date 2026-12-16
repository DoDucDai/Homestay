// Public availability is a read. A search never creates a booking or claims a payment.
const roomSearchState={version:0,active:false,dirty:false,busy:false,result:null,params:null,detail:null,initialized:false,suggestions:true};
let alternativeRequest=0, alternativeVisitRecorded=false;
let roomSearchAmenities={wifi:'Wi-Fi',air_conditioning:'Điều hòa',kitchen:'Khu bếp',projector:'Máy chiếu',bathtub:'Bồn tắm',balcony:'Ban công',private_bathroom:'Phòng tắm riêng',hot_water:'Nước nóng',toiletries:'Đồ dùng vệ sinh',sofa:'Sofa',reading_corner:'Góc đọc / thư giãn'};
const searchEl=id=>document.getElementById('room-search-'+id);
function roomAmenityLabel(code){return roomSearchAmenities[code]||code;}
function roomPublicRead(path){return readPageJson(path);}
function searchControls(){
    if(roomSearchState.detail && typeof quoteControls==='function')quoteControls();
    searchEl('submit').disabled=roomSearchState.busy;searchEl('submit').setAttribute('aria-busy',String(roomSearchState.busy));
    searchEl('prev').hidden=!roomSearchState.active||roomSearchState.dirty||!roomSearchState.result||roomSearchState.result.offset===0;
    searchEl('next').hidden=!roomSearchState.active||roomSearchState.dirty||!roomSearchState.result?.hasMore;
    searchEl('prev').disabled=roomSearchState.busy;searchEl('next').disabled=roomSearchState.busy;
}
function searchMode(){
    const hour=searchEl('mode').value==='Hour';
    document.querySelectorAll('[data-search-night]').forEach(node=>node.hidden=hour);
    document.querySelectorAll('[data-search-hour]').forEach(node=>node.hidden=!hour);
    searchEl('start').disabled=hour&&searchEl('now').checked;searchEl('end').disabled=hour&&searchEl('now').checked;
    searchEl('duration').disabled=!hour||!searchEl('now').checked;
    searchEl('duration').hidden=!hour||!searchEl('now').checked;
    searchEl('duration-label').hidden=searchEl('duration').hidden;
}
function updateCheckoutMinimum(adjustCheckout=false){
    const checkin=searchEl('checkin-date').value,checkout=searchEl('checkout-date');
    const day=Date.parse(checkin+'T00:00:00Z');
    checkout.min=Number.isFinite(day)?new Date(day+86400000).toISOString().slice(0,10):vietnamToday(1);
    if(adjustCheckout&&checkout.value<checkout.min)checkout.value=checkout.min;
}
function renderReservationEstimate(roomTotal=null){
    const panel=document.getElementById('reservation-estimate');
    const room=document.getElementById('explore-detail-estimate');
    if(roomTotal===null){panel.hidden=true;room.textContent='';return;}
    const serviceTotal=typeof exploreServicePicker!=='undefined'&&exploreServicePicker?exploreServicePicker.estimatedTotal():0;
    room.textContent=exploreMoney(roomTotal);
    document.getElementById('reservation-service-total').textContent=serviceTotal===null?'Kiểm tra lựa chọn':exploreMoney(serviceTotal);
    const total=serviceTotal===null?'—':exploreMoney(Number(roomTotal)+serviceTotal);
    document.getElementById('reservation-grand-total').textContent=total;
    document.getElementById('reservation-quick-total').textContent=total;
    panel.hidden=false;
}
function showRoomSearchChoice(){
    if(!roomSearchState.detail)return;
    const hour=searchEl('mode').value==='Hour', now=searchEl('now').checked;
    const dates=hour?(now?'Nhận ngay · '+searchEl('duration').value+' phút':
        [searchEl('start').value,searchEl('end').value].filter(Boolean).map(value=>stayTimeLabel(value+'+07:00')).join(' → ')):
        [searchEl('checkin-date').value,searchEl('checkout-date').value].filter(Boolean).map(value=>value.split('-').reverse().join('/')).join(' → ');
    searchEl('choice').textContent=[hour?'Theo giờ':'Qua đêm',dates,searchEl('guests').value?searchEl('guests').value+' khách':'Chưa chọn số khách'].filter(Boolean).join(' · ');
}
function roomSearchChanged(){
    if(typeof RoomChoices!=='undefined')RoomChoices.changed();
    searchFeedback.refresh();
    searchEl('status').textContent='';
    searchEl('status').removeAttribute('data-feedback');
    if(typeof invalidateGuestQuote==='function')invalidateGuestQuote();
    roomSearchState.version++;roomSearchState.busy=false;
    showRoomAlternativeControls(null);
    showRoomWatch(false);
    if(new URLSearchParams(window.location.search).get('from')==='alternative'){
        const current=new URL(window.location.href);
        current.searchParams.delete('from');window.history.replaceState(null,'',current);
    }
    if(roomSearchState.active){
        roomSearchState.dirty=true;exploreRooms=[];renderExploreRooms();
        if (!roomSearchState.detail && searchEl('errors').hidden)
            searchEl('status').textContent='Lựa chọn đã đổi. Bấm Tìm phòng để cập nhật kết quả.';
    }
    else if(!roomSearchState.detail)renderExploreRooms();
    if(roomSearchState.detail){
        document.getElementById('explore-book-link').hidden=true;
        document.getElementById('explore-detail-availability').textContent='Lựa chọn đã đổi. Áp dụng lịch để cập nhật giá và tình trạng phòng.';
        renderReservationEstimate();
    }
    searchMode();showRoomSearchChoice();searchControls();
    if(typeof exploreServicePicker!=='undefined'&&exploreServicePicker?.none)exploreServicePicker.render(true);
}
function showRoomWatch(visible) {
    const panel=searchEl('watch');
    if(!panel)return;
    panel.hidden=!visible;
    searchEl('watch-submit').disabled=false;
    searchEl('watch-link').hidden=true;
    searchEl('watch-status').textContent='';
}
async function createRoomWatch() {
    const button=searchEl('watch-submit'),status=searchEl('watch-status');
    if(searchEl('watch').hidden||button.disabled||!roomSearchState.params)return;
    const version=roomSearchState.version;
    const filters=new URLSearchParams(roomSearchState.params);
    filters.delete('offset');filters.delete('limit');filters.delete('sort');
    if(roomSearchState.detail)filters.set('room',String(roomSearchState.detail.roomId));
    const current=new URL(window.location.href);
    current.searchParams.set('watch','1');
    window.history.replaceState(null,'',current);
    button.disabled=true;
    status.textContent='Đang lưu lịch theo dõi…';
    try {
        if(!await checkLogin()){
            if(version===roomSearchState.version)goToLogin();
            return;
        }
        if(version!==roomSearchState.version)return;
        const result=await apiPost('/guest/room-watches',Object.fromEntries(filters));
        if(version!==roomSearchState.version)return;
        if(result.available){
            await submitRoomSearch(0,true);
            return;
        }
        status.textContent='Đã lưu lịch theo dõi.';
        successToast('Đã lưu lịch theo dõi phòng trống.');
        searchEl('watch-link').hidden=false;
    } catch(error) {
        if(version!==roomSearchState.version)return;
        status.textContent=error.status===401?'Đăng nhập để lưu lịch theo dõi.':error.message;
        button.disabled=false;
    }
}
function scheduledHour() {
    return searchEl('mode').value==='Hour' && !searchEl('now').checked;
}
function budgetError(value, input) {
    if (input.validity?.badInput || (value && (!/^\d+$/.test(value) || Number(value)>999999999999)))
        return 'Ngân sách phải là số nguyên từ 0 đến 999.999.999.999 đồng.';
    return '';
}
let quoteNeedsGuests=false;
const searchRules = {
    'room-search-guests': (value,input) => {
        if (value==='' && !input.validity?.badInput) {
            if(roomSearchState.rebook)return 'Nhập số khách để tìm phòng phù hợp cho lần ở mới.';
            return quoteNeedsGuests ? 'Nhập số khách trước khi lấy báo giá.' : '';
        }
        return Number.isInteger(Number(value)) && value>=1 && value<=20 ? '' : 'Số khách phải là số nguyên từ 1 đến 20.';
    },
    'room-search-checkin-date': value => {
        if (searchEl('mode').value!=='Night') return '';
        if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return 'Chọn ngày nhận phòng.';
        return value<vietnamToday() ? 'Chọn ngày nhận từ hôm nay.' : '';
    },
    'room-search-checkout-date': value => {
        if (searchEl('mode').value!=='Night') return '';
        if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return 'Chọn ngày trả phòng.';
        const start=searchEl('checkin-date').value;
        if (value<=start) return 'Ngày trả phải sau ngày nhận.';
        return Date.parse(value)-Date.parse(start)>90*86400000 ? 'Chọn tối đa 90 đêm.' : '';
    },
    'room-search-start': value => {
        if (!scheduledHour()) return '';
        if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value)) return 'Chọn ngày và giờ nhận phòng.';
        return value<vietnamNow().slice(0,16) ? 'Giờ nhận không được ở quá khứ (giờ Việt Nam).' : '';
    },
    'room-search-end': value => {
        if (!scheduledHour()) return '';
        if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value)) return 'Chọn ngày và giờ trả phòng.';
        const start=searchEl('start').value;
        if (value<=start) return 'Giờ trả phải sau giờ nhận.';
        return Date.parse(value+'+07:00')-Date.parse(start+'+07:00')>7*86400000 ? 'Đặt theo giờ tối đa 7 ngày.' : '';
    },
    'room-search-duration': value => {
        if (searchEl('mode').value!=='Hour'||!searchEl('now').checked) return '';
        return Number.isInteger(Number(value)) && value>=1 && value<=10080 ? '' : 'Thời lượng phải từ 1 đến 10.080 phút.';
    },
    'room-search-min': budgetError,
    'room-search-max': (value,input) => {
        const min=searchEl('min').value;
        return budgetError(value,input) || (min && value && Number(min)>Number(value) ? 'Ngân sách tối đa phải từ mức tối thiểu trở lên.' : '');
    }
};
const searchFeedback=formFeedback('room-search-errors',searchRules);
function roomSearchParams(offset=0){
    const params=new URLSearchParams(),mode=searchEl('mode').value;
    if(!['Night','Hour'].includes(mode))throw Error('Chọn hình thức lưu trú.');
    for (const [id,validate] of Object.entries(searchRules)) {
        const input=document.getElementById(id);
        const message=validate(input.value,input);
        if (message) throw Error(message);
    }
    params.set('billingUnit',mode);
    if(mode==='Night'){
        params.set('checkinDate',searchEl('checkin-date').value);
        params.set('checkoutDate',searchEl('checkout-date').value);
    }else if(searchEl('now').checked){
        params.set('startMode','Now');params.set('durationMinutes',String(Number(searchEl('duration').value)));
    }else{
        params.set('checkinAt',searchEl('start').value+'+07:00');params.set('checkoutAt',searchEl('end').value+'+07:00');
    }
    const guests=searchEl('guests').value;
    if(guests!=='')params.set('guests',String(Number(guests)));
    params.set('includeSuggestions',String(roomSearchState.suggestions));
    for(const [id,key] of [['explore-property','propertyId'],['explore-type','type'],['explore-search','q'],['explore-sort','sort'],['room-search-amenity','amenities'],['room-search-min','minTotal'],['room-search-max','maxTotal']]){
        const value=document.getElementById(id).value.trim();if(value)params.set(key,value);
    }
    const exactCode=new URLSearchParams(window.location.search).get('roomCode');
    if(exactCode&&params.get('q')===exactCode)params.set('roomCode',exactCode);
    params.set('limit','24');params.set('offset',String(offset));return params;
}
function roomSearchLink(room){
    const query=new URLSearchParams(roomSearchState.active&&!roomSearchState.dirty?roomSearchState.params:window.location.search);
    query.set('room',String(room.roomId));
    if(roomSearchState.active&&!roomSearchState.dirty)query.set('search','1');else query.delete('search');
    return roomPickerPage()+'?'+query.toString();
}
function roomSearchCount(count){
    if(roomSearchState.busy)return '';
    if(roomSearchState.dirty)return 'Cần kiểm tra lại theo lựa chọn mới';
    return roomSearchState.active&&roomSearchState.result?count+' / '+roomSearchState.result.totalMatches+' phòng phù hợp lịch':count+' phòng trong danh mục';
}
function roomSearchEmpty(){
    if(roomSearchState.dirty)return 'Lựa chọn đã thay đổi. Bấm Tìm phòng để xem kết quả mới.';
    const reasons=roomSearchState.result?.excluded||{};
    let text='Không tìm thấy phòng phù hợp. Thử thời gian, cơ sở hoặc bộ lọc khác.';
    if(reasons.CAPACITY_UNCONFIRMED)text+=' Có phòng chưa xác nhận sức chứa; vui lòng liên hệ cơ sở.';
    if(reasons.UNAVAILABLE||reasons.MAINTENANCE)text+=' Một số phòng đã kín lịch, đang dọn hoặc tạm ngừng nhận khách.';
    return text;
}
function showRoomAlternativeControls(params){
    alternativeRequest++;
    searchEl('similar').hidden=true;
    if(!searchEl('alternatives'))return;
    searchEl('alternatives').hidden=!params;
    searchEl('alternative-list').replaceChildren();
    searchEl('alternative-status').textContent='';
    searchEl('alternative-load').disabled=false;
    searchEl('alternative-load').hidden=false;
    searchEl('alternative-expand').hidden=!(params?.has('propertyId')||roomSearchState.detail?.propertyId);
    searchEl('alternative-expand').disabled=false;
    searchEl('alternative-edit').hidden=true;
    searchEl('alternative-edit').textContent=roomSearchState.detail?'Đổi lịch đã chọn':'Đổi lịch hoặc bộ lọc';
}
function renderRoomAlternative(option){
    const {room,filters,shiftMinutes}=option;
    const card=document.createElement('li');
    const title=document.createElement('h3');
    title.textContent=[room.roomCode,room.roomName].filter(Boolean).join(' · ');
    card.append(title);
    function description(value){const p=document.createElement('p');p.textContent=value;card.append(p);}
    const span=filters.billingUnit==='Hour'?Math.abs(shiftMinutes)+' phút':Math.abs(shiftMinutes/1440)+' ngày';
    const timing=shiftMinutes===0?'Đúng lịch đã chọn':(shiftMinutes>0?'Muộn hơn ':'Sớm hơn ')+span;
    description([room.propertyName,timing].filter(Boolean).join(' · '));
    description(stayTimeLabel(room.selection.scheduledStartAt)+' → '+stayTimeLabel(room.selection.scheduledEndAt));
    description(exploreMoney(room.estimatedRoomTotal)+' cả kỳ · Chưa gồm dịch vụ');
    if(!room.availability.capacityConfirmed)description('Sức chứa và tiện nghi cần cơ sở xác nhận.');
    const link=document.createElement('a');
    const query=new URLSearchParams(filters);
    query.delete('limit');query.set('room',String(room.roomId));query.set('search','1');query.set('from','alternative');
    link.href='reserve.html?'+query;
    link.className='btn btn-secondary';
    link.textContent=shiftMinutes===0?'Xem phòng này':'Chọn lịch này';
    card.append(link);
    return card;
}
function similarRoomFilters(params){
    const query=new URLSearchParams(params);
    query.set('propertyId',roomSearchState.detail.propertyId);
    query.set('type',roomSearchState.detail.roomType);
    query.set('includeSuggestions','false');
    query.delete('roomCode');
    query.delete('q');
    return query;
}
async function loadRoomAlternatives(params, allowOtherProperties=false){
    const request=++alternativeRequest;
    const status=searchEl('alternative-status'),list=searchEl('alternative-list');
    const load=searchEl('alternative-load'),expand=searchEl('alternative-expand');
    list.replaceChildren();load.disabled=true;expand.disabled=true;
    status.textContent='Đang kiểm tra các lịch gần nhất…';
    const rebook=roomSearchState.rebook&&new URLSearchParams(params).has('guests');
    const query=rebook?similarRoomFilters(params):new URLSearchParams(params);
    if(rebook){
        query.set('rebookRoomId',roomSearchState.detail.roomId);
        status.textContent='Đang tìm phòng cùng loại theo lịch đã chọn và các lịch gần nhất…';
    }
    if(!query.has('propertyId')&&roomSearchState.detail?.propertyId){
        query.set('propertyId',String(roomSearchState.detail.propertyId));
    }
    if(allowOtherProperties)query.set('allowOtherProperties','true');
    try{
        const result=await roomPublicRead('/api/public/rooms/alternatives?'+query);
        if(request!==alternativeRequest)return;
        if(result.success!==true || !Array.isArray(result.alternatives))throw Error('Chưa kiểm tra được lịch gần nhất.');
        list.replaceChildren(...result.alternatives.map(renderRoomAlternative));
        status.textContent=result.alternatives.length
            ? 'Đã tra lúc '+stayTimeLabel(result.checkedAt)+'. Giá tạm tính, chưa giữ chỗ.'
            : 'Chưa có lịch gần nhất khớp bộ lọc. Bạn có thể đổi lịch, cơ sở hoặc ngân sách.';
        load.hidden=true;
        expand.hidden=allowOtherProperties||!query.has('propertyId');
        searchEl('alternative-edit').hidden=false;
    }catch{
        if(request!==alternativeRequest)return;
        status.textContent='Chưa kiểm tra được lịch gần nhất. Hãy thử lại.';
        load.hidden=false;
    }finally{
        if(request===alternativeRequest){load.disabled=false;expand.disabled=false;}
    }
}
async function submitRoomSearch(offset=0, moveFocus=false){
    if(typeof invalidateGuestQuote==='function')invalidateGuestQuote();
    quoteNeedsGuests=false;
    searchEl('status').removeAttribute('data-feedback');
    let params;
    try{params=roomSearchParams(offset);searchFeedback.refresh();}
    catch(error){
        roomSearchChanged();
        if (budgetError(searchEl('min').value,searchEl('min')) || searchRules['room-search-max'](searchEl('max').value,searchEl('max'))) {
            searchEl('filters').hidden=false;
            searchEl('filters').open=true;
        }
        searchEl('status').textContent=searchFeedback.check() ? error.message : '';
        return;
    }
    const version=++roomSearchState.version;
    showRoomAlternativeControls(null);
    showRoomWatch(false);
    if(typeof RoomChoices!=='undefined')RoomChoices.changed();
    roomSearchState.busy=true;roomSearchState.active=true;roomSearchState.dirty=true;roomSearchState.params=params.toString();
    if(!roomSearchState.detail){exploreRooms=[];renderExploreRooms();}
    else{
        document.getElementById('explore-book-link').hidden=true;
        document.getElementById('explore-detail-availability').textContent='Đang kiểm tra lịch…';
        renderReservationEstimate();
    }
    searchEl('status').textContent='Đang kiểm tra lịch, số khách và giá tạm tính…';searchControls();
    const path=roomSearchState.detail?'/api/public/rooms/'+roomSearchState.detail.roomId+'/availability':'/api/public/rooms/search';
    try{
        const saved=new URLSearchParams(window.location.search);
        const source=saved.get('from');
        const requestParams=new URLSearchParams(params);
        if(!roomSearchState.detail&&globalThis.crypto?.randomUUID)requestParams.set('eventId',crypto.randomUUID());
        if(source==='alternative'&&!alternativeVisitRecorded&&roomSearchState.detail){
            requestParams.set('from',source);alternativeVisitRecorded=true;
        }
        const result=await roomPublicRead(path+'?'+requestParams);if(version!==roomSearchState.version)return;
        if(result.success!==true)throw Error(result.message||'Chưa kiểm tra được phòng.');
        roomSearchState.busy=false;
        roomSearchState.dirty=false;
        if(roomSearchState.detail){
            const room=result.room;if(!room||room.roomId!==roomSearchState.detail.roomId||!room.availability)throw Error('Kết quả phòng không hợp lệ.');
            renderExploreDetail(room,{refreshPhoto:false});roomSearchState.detail=room;
            document.getElementById('explore-detail-availability').textContent=room.availability.message+(room.availability.capacityConfirmed?'':' Thông tin sức chứa/tiện nghi chưa được xác nhận thực tế.');
            renderReservationEstimate(room.availability.available?room.estimatedRoomTotal??null:null);
            document.getElementById('explore-book-link').hidden=!room.availability.available;
            document.getElementById('explore-book-link').href='reserve.html?'+new URLSearchParams({...Object.fromEntries(params),room:String(room.roomId),search:'1'});
            searchEl('status').textContent=room.availability.available?'Đã kiểm tra lịch. Kết quả chưa giữ chỗ.':room.availability.message;
            showRoomSearchChoice();
            if(room.availability.available&&moveFocus){
                searchEl('edit').open=false;
                searchEl('edit').querySelector('summary')?.focus();
            }
        }else{
            exploreRooms=expectList(result.rooms);if(!Number.isInteger(result.totalMatches)||result.totalMatches<0)throw Error('Số lượng kết quả chưa hợp lệ.');
            roomSearchState.result=result;renderExploreRooms();
            searchEl('status').textContent='Đã kiểm tra lúc '+stayTimeLabel(result.checkedAt)+'. Giá tạm tính chưa gồm dịch vụ, kết quả chưa giữ chỗ.';
        }
        const query=new URLSearchParams(params);if(roomSearchState.detail)query.set('room',String(roomSearchState.detail.roomId));
        if(roomSearchState.rebook)query.set('from','rebook');
        else if(source==='alternative')query.set('from',source);
        const empty=roomSearchState.detail?result.room.availability.reasonCode==='UNAVAILABLE':result.totalMatches===0;
        const canWatch=empty&&params.get('startMode')!=='Now';
        const resumeWatch=canWatch&&saved.get('watch')==='1';
        if(resumeWatch)query.set('watch','1');
        query.set('search','1');window.history.replaceState(null,'',roomPickerPage()+'?'+query.toString());
        const back=document.getElementById('explore-back-link');query.delete('room');query.delete('from');query.delete('watch');back.href=roomPickerPage()+'?'+query.toString();
        back.textContent='← Kết quả tìm phòng';
        showRoomAlternativeControls(params);
        showRoomWatch(canWatch);
        const needsReplacement=roomSearchState.rebook&&!result.room.availability.available;
        if(roomSearchState.rebook){
            const similar=similarRoomFilters(params);
            similar.set('search','1');
            searchEl('similar').href='reserve.html?'+similar;
            searchEl('similar').hidden=false;
        }
        if((empty||needsReplacement)&&searchEl('alternatives')){
            if(roomSearchState.detail)searchEl('edit').open=true;
            void loadRoomAlternatives(params);
        }
        if(!roomSearchState.detail&&moveFocus){
            searchEl('filters').open=false;
            const results=document.getElementById(empty?'room-alternatives-title':'explore-count');
            results.focus?.({preventScroll:true});
            results.scrollIntoView?.({block:'start'});
        }
        if(resumeWatch)searchEl('watch-submit')?.focus();
    }catch(error){
        if(version!==roomSearchState.version)return;
        roomSearchState.busy=false;
        roomSearchState.dirty=true;
        if(!roomSearchState.detail){exploreRooms=[];renderExploreRooms();}
        else document.getElementById('explore-detail-availability').textContent='Chưa kiểm tra được khả dụng. Hãy thử lại.';
        searchEl('status').setAttribute('data-feedback','error');
        searchEl('status').textContent=error.message||'Không tải được kết quả. Hãy thử lại.';
    }finally{if(version===roomSearchState.version){roomSearchState.busy=false;searchControls();}}
}
async function loadRoomSearchFilters() {
    try {
        return await Promise.all([roomPublicRead('/api/public/rooms/options'), roomPublicRead('/api/public/properties')]);
    } catch {
        return null;
    }
}
async function initRoomSearch(detail, filters){
    roomSearchState.detail=detail;
    if(roomSearchState.initialized)return;roomSearchState.initialized=true;
    searchEl('checkin-date').value=vietnamToday();searchEl('checkin-date').min=vietnamToday();searchEl('checkout-date').value=vietnamToday(1);
    const start=new Date(Date.now()+425*60000).toISOString().slice(0,16);
    searchEl('start').value=start;searchEl('end').value=new Date(Date.parse(start+'+07:00')+540*60000).toISOString().slice(0,16);
    searchEl('duration').value='120';
    const saved=new URLSearchParams(window.location.search);
    if(roomPickerPage()==='reserve.html'&&!saved.has('guests')&&!saved.has('search'))searchEl('guests').value='2';
    if(detail && !saved.has('search'))searchEl('edit').open=true;
    roomSearchState.rebook=Boolean(detail&&saved.get('from')==='rebook');
    if(roomSearchState.rebook){
        searchEl('status').textContent='Đặt lại '+detail.roomName+' · Chọn lịch mới để kiểm tra chỗ trống và giá hiện tại.';
        document.getElementById('room-alternatives-title').textContent='Phòng cùng loại và lịch gần nhất';
    }
    for(const [key,id] of [['billingUnit','mode'],['checkinDate','checkin-date'],['checkoutDate','checkout-date'],['guests','guests'],['durationMinutes','duration'],['amenities','amenity'],['minTotal','min'],['maxTotal','max']])if(saved.has(key))searchEl(id).value=saved.get(key);
    updateCheckoutMinimum();
    for(const [key,id] of [['checkinAt','start'],['checkoutAt','end']])if(saved.has(key)&&Number.isFinite(Date.parse(saved.get(key))))searchEl(id).value=new Date(Date.parse(saved.get(key))+420*60000).toISOString().slice(0,16);
    roomSearchState.suggestions=!roomSearchState.rebook && saved.get('includeSuggestions')!=='false';
    searchEl('now').checked=saved.get('startMode')==='Now';
    if(detail&&saved.has('type')){
        const type=document.getElementById('explore-type');
        type.append(selectOption(saved.get('type'),saved.get('type')));
    }
    for(const [key,id] of [['propertyId','explore-property'],['type','explore-type'],['q','explore-search'],['sort','explore-sort']])if(saved.has(key))document.getElementById(id).value=saved.get(key);
    if(saved.has('roomCode')&&!saved.has('q'))document.getElementById('explore-search').value=saved.get('roomCode');
    roomSearchState.preparing=Boolean(detail);
    const initialVersion=roomSearchState.version;
    bindRoomSearch(detail);
    searchMode();showRoomSearchChoice();searchControls();
    searchEl('form').removeAttribute('inert');
    if(roomPickerPage()==='reserve.html'){
        initReservationCalendar(searchEl('calendar'),{
            checkin:searchEl('checkin-date'),checkout:searchEl('checkout-date'),mode:searchEl('mode'),now:searchEl('now'),
            startTime:searchEl('start'),endTime:searchEl('end'),
            onChange(){updateCheckoutMinimum();roomSearchChanged();}
        });
    }
    // Service options depend on the room, not on the property and amenity lists.
    const servicesReady=detail&&typeof initExploreServicePicker==='function' ? initExploreServicePicker() : null;
    const filterData = await (filters || loadRoomSearchFilters());
    if (filterData) {
        const [options,properties] = filterData;
        if(options.amenities){
            roomSearchAmenities=options.amenities;
            const select=searchEl('amenity'),chosen=roomSearchState.version!==initialVersion?select.value:saved.get('amenities')||select.value;
            select.replaceChildren(selectOption('','Chưa chọn'));
            for(const [code,label]of Object.entries(options.amenities))select.append(selectOption(code,label));
            const combination=chosen.split(',');
            if(combination.length>1&&combination.every(code=>Object.hasOwn(options.amenities,code)))
                select.append(selectOption(chosen,combination.map(code=>options.amenities[code]).join(' + ')));
            select.value=chosen;
        }
        const select=document.getElementById('explore-property'),chosen=roomSearchState.version!==initialVersion?select.value:saved.get('propertyId')||saved.get('property')||select.value;
        select.replaceChildren(selectOption('','Tất cả cơ sở'));for(const property of expectList(properties))select.append(selectOption(property.propertyId,property.propertyName));select.value=chosen;
    } else {searchEl('status').textContent='Một số bộ lọc chưa tải được. Bạn vẫn có thể kiểm tra lịch hoặc thử tải lại.';}
    if(detail)renderExploreFacts(detail);
    let resumeQuote=false;
    if(servicesReady){
        await servicesReady;
        if(roomSearchState.version===initialVersion)resumeQuote=restoreReservationServices(saved);
    }
    const autoSearch=saved.get('search')==='1'&&roomSearchState.version===initialVersion;
    if(autoSearch)await submitRoomSearch(Number(saved.get('offset')||0));
    else if(!detail && !roomSearchState.active && roomSearchState.version===initialVersion && (saved.has('q') || saved.has('sort') || saved.has('type') || saved.has('propertyId') || saved.has('property')))renderExploreRooms();
    roomSearchState.preparing=false;searchControls();
    const restoredVersion=initialVersion+(autoSearch?1:0);
    if(detail&&saved.get('quote')&&roomSearchState.version===restoredVersion&&typeof restoreGuestQuote==='function')await restoreGuestQuote(saved.get('quote'));
    else if(resumeQuote&&roomSearchState.detail?.availability?.available&&await checkLogin()&&roomSearchState.version===restoredVersion)await createGuestQuote();
}
function bindRoomSearch(detail){
    searchEl('checkin-date').addEventListener('input',()=>{updateCheckoutMinimum(true);roomSearchChanged();});
    for(const id of ['mode','checkout-date','start','end','now','duration','guests','amenity','min','max'])searchEl(id).addEventListener('input',roomSearchChanged);
    searchEl('form').addEventListener('submit',event=>{event.preventDefault();submitRoomSearch(0,true);});
    searchEl('prev').addEventListener('click',()=>submitRoomSearch(Math.max(0,roomSearchState.result.offset-24),true));
    searchEl('next').addEventListener('click',()=>submitRoomSearch(roomSearchState.result.offset+24,true));
    searchEl('alternative-load')?.addEventListener('click',()=>loadRoomAlternatives(roomSearchState.params));
    searchEl('watch-submit')?.addEventListener('click',createRoomWatch);
    searchEl('alternative-expand')?.addEventListener('click',()=>loadRoomAlternatives(roomSearchState.params,true));
    searchEl('alternative-edit')?.addEventListener('click',()=>{
        if(detail)searchEl('edit').open=true;
        else searchEl('filters').open=true;
        searchEl('mode').focus();
    });
    if(detail){
        searchEl('submit').textContent='Áp dụng lịch';
        searchEl('guests').placeholder='Cần để xem giá';
    }
    searchEl('reset').addEventListener('click',()=>{roomSearchState.version++;const query=new URLSearchParams();if(detail)query.set('room',String(detail.roomId));window.location.href=roomPickerPage()+(query.size?'?'+query.toString():'');});
}
