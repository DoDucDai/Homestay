// The homepage and booking page use the same calendar and submit the dates in their regular inputs.
function initReservationCalendar(calendar,{checkin,checkout,mode,now,startTime,endTime,onChange}) {
    const id=calendar.id;
    calendar.innerHTML=`
        <div class="reservation-calendar-heading">
            <button id="${id}-prev" type="button" aria-label="Tháng trước">‹</button>
            <h2 id="${id}-month" aria-live="polite"></h2>
            <button id="${id}-next" type="button" aria-label="Tháng sau">›</button>
        </div>
        <div class="reservation-calendar-week" aria-hidden="true"><span>T2</span><span>T3</span><span>T4</span><span>T5</span><span>T6</span><span>T7</span><span>CN</span></div>
        <div id="${id}-days" class="reservation-calendar-days" role="group" aria-labelledby="${id}-month" aria-describedby="${id}-hint"></div>
        <p id="${id}-hint" class="reservation-calendar-hint" aria-live="polite"></p>`;
    const find=suffix=>document.getElementById(id+'-'+suffix);
    const days=find('days'),monthHeading=find('month'),hint=find('hint');
    const previous=find('prev'),next=find('next');
    const dateLabel=new Intl.DateTimeFormat('vi-VN',{weekday:'long',day:'numeric',month:'numeric',year:'numeric',timeZone:'UTC'});
    const dayMs=86400000;
    let month,focusedDay,selectingCheckout=false;
    const dayDate=key=>new Date(key+'T00:00:00Z');
    const dayKey=date=>date.toISOString().slice(0,10);
    const addDays=(key,count)=>dayKey(new Date(Number(dayDate(key))+count*dayMs));
    const isHourly=()=>mode?.value==='Hour';

    function selection() {
        return isHourly()?[startTime.value.slice(0,10),'']:[checkin.value,checkout.value];
    }

    function paint() {
        const hourly=isHourly(),today=vietnamToday();
        calendar.hidden=hourly&&now.checked;
        if(calendar.hidden)return;
        const [start,end]=selection();
        const first=dayDate(month+'-01');
        const following=new Date(first);
        following.setUTCMonth(first.getUTCMonth()+1);
        const dayCount=(following-first)/dayMs;
        monthHeading.textContent='Tháng '+(first.getUTCMonth()+1)+' / '+first.getUTCFullYear();
        previous.disabled=month<=today.slice(0,7);
        next.disabled=month==='9999-12';
        if(!focusedDay?.startsWith(month)||focusedDay<today)focusedDay=month===today.slice(0,7)?today:month+'-01';
        hint.textContent=hourly?'Chọn ngày rồi chỉnh giờ.'
            :selectingCheckout?'Chọn ngày trả hoặc tìm phòng cho một đêm.'
            :'Chọn ngày nhận rồi chọn ngày trả.';

        const cells=document.createDocumentFragment();
        const leading=(first.getUTCDay()+6)%7;
        for(let i=0;i<leading;i++)cells.append(document.createElement('span'));
        for(let offset=0;offset<dayCount;offset++){
            const date=new Date(Number(first)+offset*dayMs),key=dayKey(date);
            const selected=key===start?'start':key===end?'end':start&&key>start&&key<end?'range':'';
            const description=selected==='start'?' · Ngày nhận phòng':selected==='end'?' · Ngày trả phòng':selected==='range'?' · Trong kỳ lưu trú':'';
            const button=document.createElement('button');
            button.type='button';
            button.className='reservation-calendar-day';
            button.textContent=String(date.getUTCDate());
            button.dataset.date=key;
            button.dataset.selection=selected;
            button.disabled=key<today;
            button.tabIndex=key===focusedDay?0:-1;
            button.setAttribute('aria-label',dateLabel.format(date)+description);
            button.setAttribute('aria-pressed',String(Boolean(selected)));
            if(key===today)button.setAttribute('aria-current','date');
            cells.append(button);
        }
        days.replaceChildren(cells);
    }

    function showDate(date,moveFocus=false) {
        if(!/^\d{4}-\d{2}-\d{2}$/.test(date)||!Number.isFinite(Number(dayDate(date))))date=vietnamToday();
        focusedDay=date;
        month=date.slice(0,7);
        paint();
        if(moveFocus)days.querySelector('[data-date="'+date+'"]')?.focus({preventScroll:true});
    }

    function chooseDate(date) {
        if(isHourly()){
            const currentDuration=Date.parse(endTime.value+'Z')-Date.parse(startTime.value+'Z');
            const duration=currentDuration>0&&currentDuration<=7*dayMs?currentDuration:2*3600000;
            const nextSlot=new Date(Date.now()+425*60000).toISOString().slice(0,16);
            const selection=date+'T'+(startTime.value.slice(11,16)||'14:00');
            startTime.value=nextSlot.startsWith(date)&&selection<nextSlot?nextSlot:selection;
            endTime.value=new Date(Date.parse(startTime.value+'Z')+duration).toISOString().slice(0,16);
        }else if(selectingCheckout&&date>checkin.value){
            checkout.value=date;
            selectingCheckout=false;
        }else{
            checkin.value=date;
            checkout.value=addDays(date,1);
            selectingCheckout=true;
        }
        onChange();
        showDate(date,true);
    }

    function changeMonth(offset) {
        const date=dayDate(month+'-01');
        date.setUTCMonth(date.getUTCMonth()+offset);
        const key=dayKey(date),today=vietnamToday();
        showDate(key<today?today:key);
    }

    previous.addEventListener('click',()=>changeMonth(-1));
    next.addEventListener('click',()=>changeMonth(1));
    days.addEventListener('click',event=>{
        const date=event.target.dataset.date;
        if(date&&date>=vietnamToday())chooseDate(date);
    });
    days.addEventListener('keydown',event=>{
        const date=event.target.dataset.date;
        const offset={ArrowLeft:-1,ArrowRight:1,ArrowUp:-7,ArrowDown:7}[event.key];
        if(!date||!offset)return;
        event.preventDefault();
        const target=addDays(date,offset),today=vietnamToday();
        if(target>=today&&target<='9999-12-31')showDate(target,true);
    });
    for(const input of [mode,now,checkin,checkout,startTime,endTime].filter(Boolean)){
        input.addEventListener('input',()=>{
            selectingCheckout=false;
            const today=vietnamToday();
            const date=input===checkout?checkout.value:selection()[0];
            showDate(date>=today?date:today);
        });
    }
    const today=vietnamToday(),[date]=selection();
    showDate(date>=today?date:today);
}
