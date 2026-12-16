let guestDetailsRoom=null,guestDetailsReady=false,guestDetailsBusy=false,guestDetailsVersion=0,guestDetailsRevision=0;
const guestEl=id=>document.getElementById('guest-details-'+id);
function guestDetailsControls(){
    guestEl('save').disabled=guestDetailsBusy||!guestDetailsReady;guestEl('close').disabled=guestDetailsBusy;
    guestEl('save').setAttribute('aria-busy',String(guestDetailsBusy));
    for(const id of ['guests','beds','bed-type','amenities','note','verified'])guestEl(id).disabled=guestDetailsBusy||!guestDetailsReady;
}
async function openGuestDetails(room){
    if(guestDetailsBusy||currentUser?.role!=='admin')return;
    const version=++guestDetailsVersion;guestDetailsRoom=room;guestDetailsReady=false;
    guestEl('title').textContent=room.roomCode+' · Thông tin dành cho khách';guestEl('status').textContent='Đang tải dữ liệu…';
    openModal('guest-details-modal');guestDetailsControls();
    try{
        const [facts,options]=await Promise.all([apiGet('/rooms/'+room.roomId+'/guest-details'),apiGet('/public/rooms/options')]);
        if(version!==guestDetailsVersion)return;
        guestDetailsRevision=facts.revision;guestEl('guests').value=String(facts.maxGuests??facts.demoMaxGuests??facts.suggestedGuests??'');
        guestEl('beds').value=String(facts.bedCount??'');guestEl('bed-type').value=facts.bedType||'';
        guestEl('verified').checked=facts.verified===true;guestEl('note').value=facts.evidenceNote||'';
        guestEl('source').textContent=facts.demoMaxGuests?'Sức chứa theo loại phòng mẫu. Kiểm tra số khách, giường và tiện nghi trước khi xác nhận.':facts.source==='image'?'Đã điền từ ảnh minh họa AI. Số khách là gợi ý, chưa phải sức chứa tối đa đã xác nhận.':facts.verified?'Thông tin đã được cơ sở xác nhận.':'Thông tin dự kiến / chưa xác nhận.';
        const select=guestEl('amenities');select.replaceChildren();
        for(const [code,label] of Object.entries(options.amenities)){const option=selectOption(code,label);option.selected=(facts.amenities||[]).includes(code);select.append(option);}
        guestDetailsReady=true;guestEl('status').textContent='Chỉ bật xác nhận sau khi đối chiếu thông tin thực tế.';
    }catch(error){if(version===guestDetailsVersion)guestEl('status').textContent=error.message||'Chưa tải được thông tin. Đóng và thử lại.';}
    finally{if(version===guestDetailsVersion)guestDetailsControls();}
}
function closeGuestDetails(){if(guestDetailsBusy)return;guestDetailsVersion++;guestDetailsReady=false;guestDetailsRoom=null;document.getElementById('guest-details-modal').classList.remove('show');}
async function saveGuestDetails(){
    if(!guestDetailsReady||guestDetailsBusy||!guestDetailsRoom)return;
    const number=id=>{const text=guestEl(id).value.trim();if(!text)return null;const n=Number(text);if(!Number.isInteger(n)||n<1||n>20)throw Error('Số khách/giường phải từ 1 đến 20 hoặc bỏ trống nếu chưa biết.');return n;};
    let body;
    try{
        const capacity=number('guests'),verified=guestEl('verified').checked;
        if(verified&&capacity==null)throw Error('Nhập sức chứa tối đa đã xác nhận trước khi công bố.');
        body={verified,maxGuests:verified?capacity:null,suggestedGuests:verified?null:capacity,bedCount:number('beds'),bedType:guestEl('bed-type').value.trim(),
            evidenceNote:guestEl('note').value.trim(),amenities:Array.from(guestEl('amenities').options).filter(option=>option.selected).map(option=>option.value),expectedRevision:guestDetailsRevision};
    }catch(error){guestEl('status').textContent=error.message;return;}
    guestDetailsBusy=true;guestDetailsControls();guestEl('status').textContent='Đang lưu…';
    try{
        const result=await apiPut('/rooms/'+guestDetailsRoom.roomId+'/guest-details',body);
        if(result.success!==true)throw Error(result.message||'Chưa lưu được thông tin.');
        guestDetailsBusy=false;closeGuestDetails();showAlert('Đã lưu thông tin phòng dành cho khách.','success');
    }catch(error){guestDetailsReady=false;guestEl('status').textContent=error.message+' Đóng và tải lại trước khi lưu tiếp.';}
    finally{guestDetailsBusy=false;guestDetailsControls();}
}
