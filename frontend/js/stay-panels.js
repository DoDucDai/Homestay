document.addEventListener('DOMContentLoaded',async()=>{
    const root=document.getElementById('stay-panels');
    if(!root)return;
    const user=await checkLogin();
    if(!user||user.upgradeDisabled)return;
    const admin=user.role==='admin';
    switch(root.dataset.panel){
        case 'operations':
            if(admin||user.role==='receptionist')root.append(StayInbox.operations(admin));
            if(admin)root.append(inventorySection());
            break;
        case 'wallet':
            if(user.role==='customer')root.append(StayRewards.wallet());
            break;
        case 'rules':
            if(admin)root.append(StayRewards.policy());
            break;
        case 'reports':
            if(admin)root.append(RevenueTools.report(),RevenueTools.price());
            break;
    }
});
