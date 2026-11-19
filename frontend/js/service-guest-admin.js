let servicePolicyRevision=0,servicePolicyBusy=false,servicePolicyLoadedId=null,adminRequestsEpoch=0;
const policyEl=id=>document.getElementById('service-policy-'+id);
function updateServicePolicyChoices(services){
    const select=policyEl('service'),chosen=select.value;select.replaceChildren(selectOption('','Chọn dịch vụ'));for(const item of services)select.append(selectOption(item.serviceId,item.serviceName));select.value=chosen;
}
function servicePolicyControls(){for(const node of document.querySelectorAll('#service-policy-form input,#service-policy-form select,#service-policy-form textarea,#service-policy-form button'))node.disabled=servicePolicyBusy;policyEl('save').disabled=servicePolicyBusy||servicePolicyLoadedId!==policyEl('service').value;}
async function loadServicePolicy(){
    if(servicePolicyBusy||!policyEl('service').value)return;servicePolicyBusy=true;servicePolicyControls();const id=policyEl('service').value;
    try{const result=await apiGet('/services/'+id+'/guest-policy'),p=result.policy;servicePolicyRevision=result.revision;servicePolicyLoadedId=id;
        policyEl('enabled').checked=p?.enabled||false;policyEl('confirmation').checked=p?.requiresConfirmation??true;
        for(const [id,key,fallback] of [['group','group',''],['description','description',''],['icon','icon','other'],['unit','unit','use'],['open','opensAt','09:00'],['close','closesAt','18:00'],['max','maxQuantity',10]])policyEl(id).value=p?.[key]??fallback;
        for(const option of policyEl('properties').options)option.selected=p?.propertyIds.includes(Number(option.value))||false;
        for(const node of document.querySelectorAll('[data-service-weekday]'))node.checked=p?.weekdays.includes(Number(node.value))||false;
        policyEl('status').textContent=p?'Đã tải cấu hình phiên bản '+result.revision+'.':'Chưa có cấu hình cho khách. Chọn phạm vi và điều kiện trước khi bật.';
    }catch(error){servicePolicyLoadedId=null;policyEl('status').textContent=error.message;}
    finally{servicePolicyBusy=false;servicePolicyControls();}
}
async function saveServicePolicy(){
    if(servicePolicyBusy||servicePolicyLoadedId!==policyEl('service').value)return;
    const policy={enabled:policyEl('enabled').checked,group:policyEl('group').value.trim(),description:policyEl('description').value.trim(),icon:policyEl('icon').value,unit:policyEl('unit').value,propertyIds:[...policyEl('properties').selectedOptions].map(option=>Number(option.value)),weekdays:[...document.querySelectorAll('[data-service-weekday]')].filter(node=>node.checked).map(node=>Number(node.value)),opensAt:policyEl('open').value,closesAt:policyEl('close').value,maxQuantity:Number(policyEl('max').value),requiresConfirmation:policyEl('confirmation').checked};
    servicePolicyBusy=true;servicePolicyControls();try{const result=await apiPut('/services/'+servicePolicyLoadedId+'/guest-policy',{expectedRevision:servicePolicyRevision,policy});servicePolicyRevision=result.revision;policyEl('status').textContent='Đã lưu điều kiện dịch vụ cho khách.';}catch(error){policyEl('status').textContent=error.message;}finally{servicePolicyBusy=false;servicePolicyControls();}
}
async function loadAdminServiceRequests({focus=false,requestId=null}={}){
    const id=Number(document.getElementById('service-requests-booking').value),epoch=++adminRequestsEpoch,target=document.getElementById('service-requests-content');
    if(!Number.isInteger(id)||id<1){target.textContent='Nhập mã số booking hợp lệ.';return;}
    target.textContent='Đang tải yêu cầu…';
    try{
        const result=await apiGet('/bookings/'+id+'/service-requests'+(requestId?'?request='+requestId:''));if(epoch!==adminRequestsEpoch)return;
        renderServiceRequests(target,result,true,()=>loadAdminServiceRequests({requestId}));
        document.getElementById('service-requests-status').textContent='Đặt phòng '+id+' · '+(serviceBookingLabels[result.bookingStatus]||result.bookingStatus);
        if(focus){
            const card=requestId?document.getElementById('service-request-'+requestId):null;
            const destination=card?.querySelector('textarea')??card??document.getElementById('service-requests-title');
            destination.tabIndex=destination.matches('textarea')?0:-1;
            destination.focus();
        }
    }catch(error){if(epoch===adminRequestsEpoch)target.textContent=error.message;}
}
document.addEventListener('DOMContentLoaded',async()=>{
    policyEl('service').addEventListener('change',()=>{servicePolicyLoadedId=null;servicePolicyControls();});policyEl('load').addEventListener('click',loadServicePolicy);policyEl('save').addEventListener('click',saveServicePolicy);document.getElementById('service-requests-load').addEventListener('click',loadAdminServiceRequests);
    const query=new URLSearchParams(location.search), booking=Number(query.get('booking')),requestId=Number(query.get('request'));
    if(Number.isSafeInteger(booking)&&booking>0){
        document.getElementById('service-requests-booking').value=String(booking);
        if(await checkLogin())loadAdminServiceRequests({focus:true,requestId:Number.isSafeInteger(requestId)&&requestId>0?requestId:null});
    }
    try{const properties=expectList(await responseJson(await fetch('/api/public/properties',{cache:'no-store'})));for(const item of properties)policyEl('properties').append(selectOption(item.propertyId,item.propertyName));}catch(error){policyEl('status').textContent='Chưa tải được cơ sở. Tải lại trang để cấu hình.';}
    servicePolicyControls();
});
