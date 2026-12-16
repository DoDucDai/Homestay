// Server still validates units, quantities and service times. Display totals are estimates.
// A datetime-local picker has minute precision. A 10:03:27 start admits 10:04, and an
// exclusive 11:33:27 end still admits 11:33. Keep the wall clock in Vietnam time.
function serviceMinuteBoundary(value,strict=false){
    if(!value)return '';
    const minute=value.slice(0,16);
    if(!strict&&!/^:[0-5]\d/.test(value.slice(16)))return minute;
    if(!strict&&value.slice(17,19)==='00')return minute;
    const timestamp=Date.parse(minute+'Z');
    return Number.isFinite(timestamp)?new Date(timestamp+60000).toISOString().slice(0,16):'';
}
class GuestServicePicker {
    constructor(target,selection,changed,{single=false}={}){this.target=target;this.selection=selection;this.changed=changed;this.single=single;this.items=[];this.rows=new Map();this.version=0;}
    async load(){
        const version=++this.version;this.items=[];this.rows.clear();this.none=null;this.target.replaceChildren(textNode('p','Đang tải dịch vụ…'));
        try{const choice=this.selection(),items=expectList(await apiGetPublicServices(choice.roomId));if(version!==this.version)return;this.items=items;this.render();
            if(this.pendingSelection)this.restoreSelection(this.pendingSelection);
        }
        catch(error){if(version!==this.version)return;this.target.replaceChildren(textNode('p',error.message||'Chưa tải được dịch vụ.'));this.rows.clear();const retry=actionButton('Tải lại dịch vụ','btn btn-secondary',()=>this.load());this.target.append(retry);}
    }
    render(preserve=false){
        // Keep guest-entered choices across edits to the room search. Quantities based
        // on the stay length or guest count are recalculated from the new selection.
        const previous=preserve ? new Map(this.rows) : null;
        this.rows.clear();this.target.replaceChildren();
        this.summary=textNode('p','','form-summary');
        this.summary.setAttribute('role','status');
        this.summary.hidden=true;
        this.target.append(this.summary);
        const context=this.selection();
        const items=this.items.filter(item=>context.unit!=='Hour'||item.unit!=='night');
        if(!this.single){
            this.none=document.createElement('input');this.none.type='checkbox';this.none.checked=true;const none=textNode('label','','guest-service-none');none.append(this.none,textNode('span','Không thêm dịch vụ'));
            this.none.addEventListener('change',()=>{if(this.none.checked){for(const row of this.rows.values())row.check.checked=false;}this.validate();this.changed();});this.target.append(none);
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
            time.value=serviceMinuteBoundary(context.start,context.immediate);
            if(item.unit==='guest'){quantity.value=String(context.guests||'');quantity.readOnly=true;}
            if(item.unit==='night'){
                const nights=(Date.parse(context.end?.slice(0,10))-Date.parse(context.start?.slice(0,10)))/86400000;
                quantity.value=Number.isFinite(nights)&&nights>0?String(nights):'';quantity.readOnly=true;
            }
            const qLabel=textNode('label','Số lượng ('+item.unitLabel+')'+(quantity.readOnly?'':' *')),tLabel=textNode('label','Dùng lúc (giờ Việt Nam) *');qLabel.append(quantity);tLabel.append(time);
            const errors={};
            for (const [key,input,label] of [['quantity',quantity,qLabel],['time',time,tLabel]]) {
                const error=textNode('span','','form-error');
                error.id='guest-service-'+item.serviceId+'-'+key+'-error';
                error.hidden=true;
                connectFieldError(input,error.id);
                label.append(error);
                errors[key]=error;
                input.addEventListener('blur',()=>this.validate({touched:input}));
            }
            const total=textNode('p','','guest-service-estimate');
            const updateTotal=()=>{
                const count=Number(quantity.value);
                total.textContent=Number.isInteger(count) && count>=1 && count<=item.maxQuantity
                    ? 'Tạm tính: '+formatMoney(count*Number(item.unitPrice)) : 'Kiểm tra lại số lượng';
            };
            const update=()=>{if(this.none)this.none.checked=![...this.rows.values()].some(row=>row.check.checked);updateTotal();this.validate();this.changed();};
            check.addEventListener('change',update);quantity.addEventListener('input',update);time.addEventListener('input',update);
            const fields=textNode('div','','guest-service-fields');fields.append(qLabel,tLabel,total);
            card.append(heading,textNode('p',item.description,'guest-service-description'),fields);
            fields.append(textNode('p','Phục vụ '+item.opensAt+'–'+item.closesAt+' · '+item.weekdays.map(day=>day===7?'CN':'T'+(day+1)).join(', '),'room-search-note'));
            if(item.requiresConfirmation)fields.append(textNode('p','Dịch vụ cần cơ sở xác nhận.','room-search-note'));
            const touched=new Set();
            const prior=previous?.get(item.serviceId);
            if (prior?.check.checked) {
                check.checked=true;
                if (this.none) this.none.checked=false;
                if (!quantity.readOnly) quantity.value=prior.quantity.value;
                time.value=prior.time.value;
                touched.add(time);
                touched.add(quantity);
            }
            this.rows.set(item.serviceId,{item,check,quantity,time,updateTotal,errors,touched});
            updateTotal();groups.get(item.group).append(card);
        }
        if (preserve) this.validate();
        if(this.single)this.changed();
    }
    validate({report=false,touched=null,render=true,checkSchedule=true}={}) {
        const issues=[];
        const context=this.selection();
        let visible=0;
        for (const row of this.rows.values()) {
            const {item,check,quantity,time,errors}=row;
            const selected=check.checked && (this.single || !this.none.checked);
            if (!selected) row.touched.clear();
            const count=Number(quantity.value);
            let countError='',timeError='';
            if (selected) {
                if (!Number.isInteger(count)||count<1||count>item.maxQuantity)
                    countError=quantity.readOnly ? 'Kiểm tra số khách hoặc số đêm. Tối đa '+item.maxQuantity+' '+item.unitLabel+'.'
                        : 'Số lượng phải là số nguyên từ 1 đến '+item.maxQuantity+'.';
                const at=time.value;
                if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(at)) timeError='Chọn ngày và giờ dùng dịch vụ.';
                else if (!checkSchedule) timeError=''; // Reading an old quote must not apply today's hours.
                else if (at<serviceMinuteBoundary(context.start,context.immediate)||at>=serviceMinuteBoundary(context.end))
                    timeError='Chọn giờ trong kỳ lưu trú, trước giờ trả phòng.';
                else if (at<vietnamNow().slice(0,16)) timeError='Chọn giờ dùng dịch vụ từ hiện tại trở đi.';
                else if (!item.weekdays.includes(new Date(at.slice(0,10)+'T00:00:00Z').getUTCDay() || 7))
                    timeError='Chọn ngày cơ sở phục vụ dịch vụ này.';
                else if (at.slice(11)<item.opensAt?.slice(0,5)||at.slice(11)>=item.closesAt?.slice(0,5))
                    timeError='Chọn giờ từ '+item.opensAt+' đến trước '+item.closesAt+'.';
            }
            for (const [key,input,message] of [['quantity',quantity,countError],['time',time,timeError]]) {
                if (message) issues.push({input,message});
                if (!render) continue;
                if (selected && (report || touched===input)) row.touched.add(input);
                const show=row.touched.has(input) && message;
                if (show) visible++;
                showFieldError(input,errors[key],show);
            }
        }
        if (render && this.summary) {
            this.summary.hidden=!visible;
            this.summary.textContent=visible ? 'Còn '+visible+' mục dịch vụ cần kiểm tra.' : '';
        }
        if (report && issues.length) focusInvalidField(issues[0].input);
        return issues;
    }
    restoreSelection(services){
        const notice=document.getElementById('guest-service-restore');
        const missing=services.some(item=>!this.rows.has(item.serviceId));
        this.restore(services.map(item=>({...item,kind:'service'})));
        this.pendingSelection=missing?services:null;
        notice.hidden=!missing;
        if(missing){
            const message=this.none?'Một số dịch vụ đã chọn không còn trong danh mục. Hãy kiểm tra lại lựa chọn.':
                'Chưa khôi phục được dịch vụ đã chọn. Hãy tải lại dịch vụ hoặc tiếp tục chỉ với tiền phòng.';
            const proceed=actionButton(this.none?'Dùng lựa chọn hiện tại':'Tiếp tục không kèm dịch vụ','btn btn-secondary',()=>{
                this.pendingSelection=null;
                notice.hidden=true;
                sessionStorage.removeItem('homestay-reservation-services');
                this.changed();
            });
            notice.replaceChildren(textNode('p',message,'form-error'),proceed);
        }else sessionStorage.removeItem('homestay-reservation-services');
        updateGuestServiceEstimate();
        return !missing;
    }
    requests(report=false,checkSchedule=true){
        if(this.pendingSelection)throw Error('Vui lòng kiểm tra lại dịch vụ đã chọn trước khi xem giá.');
        if(!this.single&&(!this.none||this.none.checked))return [];
        const [first]=this.validate({report,render:report,checkSchedule});
        if (first) throw Object.assign(Error(first.message),{fieldReported:report});
        const result=[];
        for(const [id,row] of this.rows){
            if(row.check.checked)result.push({serviceId:id,quantity:Number(row.quantity.value),serviceAt:row.time.value+'+07:00'});
        }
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
async function apiGetPublicServices(roomId){return readPageJson('/api/public/services?roomId='+encodeURIComponent(roomId));}
let exploreServicePicker;
async function initExploreServicePicker(){
    const target=document.getElementById('guest-service-picker');if(!target||!roomSearchState.detail)return;
    exploreServicePicker=new GuestServicePicker(target,()=>{
        const unit=searchEl('mode').value,roomId=roomSearchState.detail.roomId;
        let params;try{params=roomSearchParams();}catch{return {roomId,unit};}
        let start,end;
        if(unit==='Night'){start=params.get('checkinDate')+'T'+(roomSearchState.detail.stayPolicy?.nightCheckin||'14:00');end=params.get('checkoutDate')+'T'+(roomSearchState.detail.stayPolicy?.nightCheckout||'12:00');}
        else if(params.get('startMode')==='Now'){
            start=vietnamNow();
            end=new Date(Date.parse(start+'Z')+Number(params.get('durationMinutes'))*60000).toISOString().slice(0,19);
        }
        else{start=params.get('checkinAt');end=params.get('checkoutAt');}
        return {roomId,unit,start,end,immediate:params.get('startMode')==='Now',guests:Number(params.get('guests'))};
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
        const voucher=document.getElementById('guest-quote-voucher');
        if(voucher)voucher.value=draft.voucherCode||'';
        return exploreServicePicker.restoreSelection(draft.services);
    }catch{return false;}
}
