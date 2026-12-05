// Server still validates units, quantities and service times. Display totals are estimates.
class GuestServicePicker {
    constructor(target,selection,changed,{single=false}={}){this.target=target;this.selection=selection;this.changed=changed;this.single=single;this.items=[];this.rows=new Map();this.version=0;}
    async load(){
        const version=++this.version;this.items=[];this.rows.clear();this.none=null;this.target.replaceChildren(textNode('p','Đang tải dịch vụ…'));
        try{const choice=this.selection(),items=expectList(await apiGetPublicServices(choice.roomId));if(version!==this.version)return;this.items=items;this.render();}
        catch(error){if(version!==this.version)return;this.target.replaceChildren(textNode('p',error.message||'Chưa tải được dịch vụ.'));this.rows.clear();const retry=actionButton('Tải lại dịch vụ','btn btn-secondary',()=>this.load());this.target.append(retry);}
    }
    render(){
        this.rows.clear();this.target.replaceChildren();
        const context=this.selection();
        const items=this.items.filter(item=>context.unit!=='Hour'||item.unit!=='night');
        if(!this.single){
            this.none=document.createElement('input');this.none.type='checkbox';this.none.checked=true;const none=textNode('label','','guest-service-none');none.append(this.none,textNode('span','Không thêm dịch vụ'));
            this.none.addEventListener('change',()=>{if(this.none.checked){for(const row of this.rows.values())row.check.checked=false;}this.changed();});this.target.append(none);
        }
        if(!items.length){
            this.target.append(textNode('p',this.single?'Chưa có dịch vụ phù hợp với lượt lưu trú này.':'Chưa có dịch vụ phù hợp với hình thức lưu trú này. Bạn có thể tiếp tục với tiền phòng.','room-search-note'));
            if(this.single)this.changed();
            return;
        }
        const groups=new Map();
        for(const item of items){
            if(!groups.has(item.group)){const group=document.createElement('section');group.append(textNode('h4',item.group));group.className='guest-service-group';const grid=document.createElement('div');grid.className='guest-service-grid';group.append(grid);this.target.append(group);groups.set(item.group,grid);}
            const card=document.createElement('article');card.className='guest-service-card';const check=document.createElement('input');check.type=this.single?'radio':'checkbox';check.setAttribute('aria-label','Chọn '+item.serviceName);
            if(this.single)check.name='guest-stay-service';
            const heading=textNode('label','','guest-service-heading');
            heading.append(check,textNode('span',item.serviceName),textNode('strong',formatMoney(item.unitPrice)+' / '+item.unitLabel));
            const quantity=document.createElement('input');quantity.type='number';quantity.min='1';quantity.max=String(item.maxQuantity);quantity.value='1';quantity.setAttribute('aria-label','Số '+item.unitLabel+' · '+item.serviceName);
            const time=document.createElement('input');time.type='datetime-local';time.setAttribute('aria-label','Giờ dùng · '+item.serviceName);
            time.value=context.start?.slice(0,16)||'';
            if(item.unit==='guest'){quantity.value=String(context.guests||'');quantity.readOnly=true;}
            if(item.unit==='night'){
                const nights=(Date.parse(context.end?.slice(0,10))-Date.parse(context.start?.slice(0,10)))/86400000;
                quantity.value=Number.isFinite(nights)&&nights>0?String(nights):'';quantity.readOnly=true;
            }
            const qLabel=textNode('label','Số lượng ('+item.unitLabel+')'),tLabel=textNode('label','Dùng lúc (giờ Việt Nam)');qLabel.append(quantity);tLabel.append(time);
            const total=textNode('p','','guest-service-estimate');
            const updateTotal=()=>{total.textContent='Tạm tính: '+formatMoney(Number(quantity.value)*Number(item.unitPrice));};
            const update=()=>{if(this.none)this.none.checked=![...this.rows.values()].some(row=>row.check.checked);updateTotal();this.changed();};
            check.addEventListener('change',update);quantity.addEventListener('input',update);time.addEventListener('input',update);
            const fields=textNode('div','','guest-service-fields');fields.append(qLabel,tLabel,total);
            card.append(heading,textNode('p',item.description,'guest-service-description'),fields);
            fields.append(textNode('p','Phục vụ '+item.opensAt+'–'+item.closesAt+' · '+item.weekdays.map(day=>day===7?'CN':'T'+(day+1)).join(', '),'room-search-note'));
            if(item.requiresConfirmation)fields.append(textNode('p','Dịch vụ cần cơ sở xác nhận.','room-search-note'));
            this.rows.set(item.serviceId,{item,check,quantity,time,updateTotal});
            updateTotal();groups.get(item.group).append(card);
        }
        if(this.single)this.changed();
    }
    requests(){
        if(!this.single&&(!this.none||this.none.checked))return [];
        const result=[];
        for(const [id,row] of this.rows){if(!row.check.checked)continue;const quantity=Number(row.quantity.value);if(!Number.isInteger(quantity)||quantity<1||quantity>row.item.maxQuantity)throw Error('Số lượng chưa đúng cho '+row.item.serviceName+'.');if(!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(row.time.value))throw Error('Chọn giờ dùng '+row.item.serviceName+'.');result.push({serviceId:id,quantity,serviceAt:row.time.value+'+07:00'});}
        return result;
    }
    estimatedTotal(){
        try{return this.requests().reduce((sum,entry)=>sum+entry.quantity*Number(this.rows.get(entry.serviceId).item.unitPrice),0);}
        catch{return null;}
    }
    restore(lines){
        if(!this.none)return;for(const row of this.rows.values())row.check.checked=false;
        for(const line of lines.filter(item=>item.kind==='service')){const row=this.rows.get(line.serviceId),instant=Date.parse(line.serviceAt);if(!row||!Number.isFinite(instant))continue;row.check.checked=true;row.quantity.value=String(line.quantity);row.time.value=new Date(instant+420*60000).toISOString().slice(0,16);row.updateTotal();}
        this.none.checked=![...this.rows.values()].some(row=>row.check.checked);
    }
}
async function apiGetPublicServices(roomId){return responseJson(await fetch('/api/public/services?roomId='+encodeURIComponent(roomId),{cache:'no-store'}));}
let exploreServicePicker;
async function initExploreServicePicker(){
    const target=document.getElementById('guest-service-picker');if(!target||!roomSearchState.detail)return;
    exploreServicePicker=new GuestServicePicker(target,()=>{
        const unit=searchEl('mode').value,roomId=roomSearchState.detail.roomId;
        let params;try{params=roomSearchParams();}catch{return {roomId,unit};}
        let start,end;
        if(unit==='Night'){start=params.get('checkinDate')+'T'+(roomSearchState.detail.stayPolicy?.nightCheckin||'14:00');end=params.get('checkoutDate')+'T'+(roomSearchState.detail.stayPolicy?.nightCheckout||'12:00');}
        else if(params.get('startMode')==='Now'){start=new Date(Date.now()+420*60000).toISOString().slice(0,16);end=new Date(Date.parse(start+'+07:00')+Number(params.get('durationMinutes'))*60000+420*60000).toISOString().slice(0,16);}
        else{start=params.get('checkinAt');end=params.get('checkoutAt');}
        return {roomId,unit,start,end,guests:Number(params.get('guests'))};
    },()=>{
        if(typeof invalidateGuestQuote==='function')invalidateGuestQuote();
        updateGuestServiceEstimate();
    });await exploreServicePicker.load();
}
function updateGuestServiceEstimate(){
    const {detail,active,dirty}=roomSearchState;
    if(active&&!dirty&&detail?.availability?.available)renderReservationEstimate(detail.estimatedRoomTotal??null);
}
function restoreReservationServices(params){
    try{
        const key='homestay-reservation-services',draft=JSON.parse(sessionStorage.getItem(key));
        if(draft?.query!==params.toString())return false;
        sessionStorage.removeItem(key);
        exploreServicePicker.restore(draft.services.map(item=>({...item,kind:'service'})));
        return true;
    }catch{return false;}
}
