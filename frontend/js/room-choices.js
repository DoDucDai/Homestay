const RoomChoices=(()=>{
    const favorites=new Map(),selected=new Map(),saving=new Set();
    const intentKey='homestay-favorite-intent';
    const el=id=>document.getElementById(id);
    let loading=true,account=null,comparisonOpen=false,version=0,timer,pending;
    const scheduleKeys=['billingUnit','checkinDate','checkoutDate','checkinAt','checkoutAt','startMode','durationMinutes','guests','includeSuggestions'];

    function schedule(){
        const fields=roomSearchParams();
        const params=new URLSearchParams();
        for(const key of scheduleKeys)if(fields.has(key))params.set(key,fields.get(key));
        return params;
    }

    function linkTo(room){
        let params;
        try{params=schedule();}catch{params=new URLSearchParams();}
        if(params.has('billingUnit'))params.set('search','1');
        params.set('room',room.roomId);
        return roomPickerPage()+'?'+params;
    }

    function refreshButton(button){
        const id=Number(button.dataset.room);
        const favorite=button.dataset.choice==='favorite';
        const active=(favorite?favorites:selected).has(id);
        button.hidden=favorite&&account?.role==='receptionist';
        button.disabled=favorite?(loading||saving.has(id)):(!active&&selected.size===3);
        button.setAttribute('aria-pressed',String(active));
        button.textContent=favorite?(active?'♥ Đã lưu':'♡ Yêu thích'):(active?'✓ Đã chọn':'＋ So sánh');
        button.setAttribute('aria-label',(favorite?(active?'Bỏ yêu thích ':'Yêu thích '):(active?'Bỏ so sánh ':'So sánh '))+button.dataset.code);
    }

    function sync(){
        document.querySelectorAll('[data-choice]').forEach(refreshButton);
    }

    function controls(room,detail=false){
        const row=textNode('div','','choice-controls');
        row.append(RoomReviews.score(room));
        const buttons=textNode('div','','choice-buttons');
        function add(kind,action){
            const button=actionButton('','choice-button',action);
            button.dataset.room=String(room.roomId);
            button.dataset.code=room.roomCode;
            button.dataset.choice=kind;
            refreshButton(button);
            buttons.append(button);
        }
        add('favorite',()=>toggleFavorite(room));
        if(!detail)add('compare',()=>toggleCompare(room));
        row.append(buttons);
        return row;
    }

    function renderFavorites(){
        const list=el('favorite-list');
        el('favorite-count').textContent=String(favorites.size);
        list.replaceChildren();
        if(!account){
            const login=textNode('a','Đăng nhập để lưu và xem phòng yêu thích');
            login.href='login.html?next='+encodeURIComponent(window.location.pathname+(window.location.search||''));
            list.append(login);
        }else if(!favorites.size)list.append(textNode('p','Bạn chưa lưu phòng nào.','text-muted'));
        for(const room of favorites.values()){
            const item=textNode('div','','favorite-row');
            const link=textNode(room.bookable?'a':'span',room.roomCode+' · '+room.roomName);
            if(room.bookable)link.href=linkTo(room);
            const info=textNode('div','');
            info.append(link,textNode('p',room.propertyName+(room.bookable?'':' · Tạm dừng nhận khách'),'text-muted'));
            const remove=actionButton('Bỏ lưu','choice-button',()=>toggleFavorite(room));
            remove.disabled=saving.has(room.roomId);
            remove.setAttribute('aria-label','Bỏ lưu '+room.roomCode);
            item.append(info,remove);
            list.append(item);
        }
        sync();
    }

    async function toggleFavorite(room){
        const id=room.roomId;
        if(loading||saving.has(id))return;
        if(!account){
            const next=new URL(roomSearchLink(room),window.location.href);
            try{
                for(const [key,value] of schedule())next.searchParams.set(key,value);
            }catch{}
            try{
                sessionStorage.setItem(intentKey,JSON.stringify({id,expires:Date.now()+15*60*1000}));
                next.searchParams.set('favorite','1');
            }catch{}
            window.location.href='login.html?next='+encodeURIComponent(next.pathname+next.search);
            return;
        }
        if(account.role==='receptionist'){showAlert('Hãy dùng tài khoản khách để lưu phòng.','error');return;}
        saving.add(id);sync();
        try{
            const endpoint='/guest/favorites/'+id;
            if(favorites.has(id)){
                await apiDelete(endpoint);
                favorites.delete(id);
                successToast('Đã bỏ lưu phòng '+room.roomCode+'.');
            }else{
                await apiPut(endpoint);
                favorites.set(id,{...room,bookable:true});
                successToast('Đã lưu phòng '+room.roomCode+'.');
            }
        }catch(error){showAlert(error.message,'error');}
        finally{saving.delete(id);renderFavorites();}
    }

    function takeIntent(){
        try{
            const url=new URL(window.location.href);
            if(url.searchParams.get('favorite')==='1'){
                url.searchParams.delete('favorite');
                window.history.replaceState(null,'',url);
                const intent=JSON.parse(sessionStorage.getItem(intentKey)||'null');
                sessionStorage.removeItem(intentKey);
                if(intent?.expires>Date.now()&&intent.id===Number(url.searchParams.get('room')))pending=intent.id;
            }
        }catch{}
    }

    async function init(user){
        account=user;
        el('favorite-panel').hidden=user?.role==='receptionist';
        try{
            if(user&&user.role!=='receptionist'){
                const rooms=expectList(await apiGet('/guest/favorites'));
                favorites.clear();
                rooms.forEach(room=>favorites.set(room.roomId,room));
            }
            loading=false;
            renderFavorites();
            if(user&&pending&&!favorites.has(pending)){
                const detail=await roomPublicRead('/api/public/rooms/'+pending);
                if(detail.roomId===pending){pending=null;await toggleFavorite(detail);}
            }
        }catch(error){
            loading=false;
            sync();
            el('favorite-list').replaceChildren(textNode('p',error.message,'form-error'),
                actionButton('Thử lại','btn btn-secondary',()=>init(user)));
            showAlert(error.message,'error');
        }
    }

    function toggleCompare(room){
        if(selected.has(room.roomId))selected.delete(room.roomId);
        else if(selected.size<3)selected.set(room.roomId,room);
        else return;
        if(selected.size<2)comparisonOpen=false;
        const tray=el('compare-tray'),chips=el('compare-selection');
        tray.hidden=!selected.size;
        chips.replaceChildren();
        for(const option of selected.values()){
            const remove=actionButton(option.roomCode+' ×','choice-chip',()=>toggleCompare(option));
            remove.setAttribute('aria-label','Bỏ '+option.roomCode+' khỏi so sánh');
            chips.append(remove);
        }
        el('compare-open').disabled=selected.size<2;
        el('compare-open').textContent=selected.size<2?'Chọn thêm phòng':'So sánh '+selected.size+' phòng';
        sync();
        refresh();
    }

    function comparisonTable(rows,params){
        const table=document.createElement('table');
        table.className='comparison-table';
        const heading=document.createElement('tr');
        heading.append(textNode('th','Phòng'));
        for(const room of rows){
            const th=textNode('th','');
            th.scope='col';
            const link=textNode('a',room.roomCode+' · '+room.roomName);
            const query=new URLSearchParams(params);
            query.delete('rooms');query.set('room',room.roomId);query.set('search','1');
            link.href=roomPickerPage()+'?'+query;
            th.append(link,textNode('p',room.propertyName,'text-muted'));
            heading.append(th);
        }
        const head=document.createElement('thead'),body=document.createElement('tbody');
        head.append(heading);table.append(head,body);
        function line(title,value,style){
            const tr=document.createElement('tr');
            const label=textNode('th',title);label.scope='row';tr.append(label);
            rows.forEach(room=>tr.append(textNode('td',value(room),style?.(room)||'')));
            body.append(tr);
        }
        line('Cả kỳ',r=>r.estimatedRoomTotal==null?'Chưa có giá':exploreMoney(r.estimatedRoomTotal),()=> 'compare-price');
        line('Tình trạng',r=>r.availability.available?'Còn phòng':r.availability.message,r=>r.availability.available?'compare-ok':'compare-warn');
        line('Sức chứa',r=>exploreCapacityLabel(r));
        line('Tiện nghi',r=>r.facts?.verified?(r.facts.amenities||[]).map(roomAmenityLabel).join(', ')||'Chưa ghi nhận':'Chưa xác nhận');
        line('Nhận phòng',r=>stayTimeLabel(r.selection.scheduledStartAt));
        line('Trả phòng',r=>stayTimeLabel(r.selection.scheduledEndAt));
        return table;
    }

    async function compare(){
        const current=++version;
        const result=el('compare-result'),status=el('compare-status');
        result.replaceChildren();
        status.textContent='Đang kiểm tra giá và lịch…';
        try{
            const params=schedule();
            if(!params.has('guests'))throw Error('Nhập số khách ở phần tìm phòng để so sánh.');
            params.set('rooms',Array.from(selected.keys()).join(','));
            const data=await roomPublicRead('/api/public/rooms/compare?'+params);
            if(current!==version)return;
            result.replaceChildren(comparisonTable(expectList(data.rooms),params));
            status.textContent=data.guests+' khách · Kiểm tra lúc '+stayTimeLabel(data.checkedAt)+' · Giá tạm tính chưa gồm dịch vụ. Phòng chưa được giữ.';
        }catch(error){if(current===version)status.textContent=error.message;}
    }

    function refresh(){
        version++;clearTimeout(timer);
        el('compare-panel').hidden=!comparisonOpen;
        if(!comparisonOpen)return;
        el('compare-result').replaceChildren();
        el('compare-status').textContent='Đang cập nhật…';
        timer=setTimeout(compare,300);
    }

    function changed(){
        if(el('favorite-panel').open&&!loading)renderFavorites();
        refresh();
    }

    function bind(){
        takeIntent();
        el('favorite-panel').ontoggle=()=>{if(el('favorite-panel').open&&!loading)renderFavorites();};
        el('compare-open').onclick=()=>{
            if(selected.size<2)return;
            clearTimeout(timer);
            comparisonOpen=true;
            el('compare-panel').hidden=false;
            compare();
            el('compare-heading').focus();
            el('compare-panel').scrollIntoView({block:'start'});
        };
        el('compare-edit').onclick=()=>{searchEl('guests').focus();};
        el('compare-close').onclick=()=>{comparisonOpen=false;refresh();el('compare-open').focus();};
    }
    return {controls,bind,init,changed};
})();
