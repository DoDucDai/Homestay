// Conceal cached booking data while the browser revalidates the session after a tab switch.
let privateWorkspaceChecking=false,privateWorkspaceClosed=false,privateWorkspaceFeedback;
let privateWorkspacePageActive=true;
function hidePrivateWorkspace(){document.body.style.visibility='hidden';}
function closePrivateWorkspace(){
    if(privateWorkspaceClosed)return;
    privateWorkspaceClosed=true;
    hidePrivateWorkspace();
    document.body.replaceChildren();
    resetAuth();goToLogin();
}
async function recheckPrivateWorkspace(){
    if(privateWorkspaceChecking||privateWorkspaceClosed||!privateWorkspacePageActive||document.hidden)return;
    privateWorkspaceChecking=true;
    privateWorkspaceFeedback?.remove();
    hidePrivateWorkspace();
    const previous=currentUser;
    try{
        const response=await fetch(API_BASE+'/auth/me',{credentials:'include',cache:'no-store'});
        if(privateWorkspaceClosed)return;
        if(response.status===401||response.status===403){closePrivateWorkspace();return;}
        const {user}=await responseJson(response);
        if(privateWorkspaceClosed)return;
        if(!user?.userId)throw new Error('Chưa xác minh được phiên.');
        if(previous&&(previous.userId!==user.userId||previous.role!==user.role)){location.reload();return;}
        if(privateWorkspacePageActive&&!document.hidden)document.body.style.visibility='visible';
    }catch{
        if(privateWorkspaceClosed||document.hidden)return;
        privateWorkspaceFeedback=textNode('div','Chưa xác minh được phiên đăng nhập.','session-status');
        privateWorkspaceFeedback.style.visibility='visible';
        privateWorkspaceFeedback.setAttribute('role','status');
        privateWorkspaceFeedback.append(actionButton('Thử lại','btn btn-secondary',recheckPrivateWorkspace));
        document.body.prepend(privateWorkspaceFeedback);
    }finally{privateWorkspaceChecking=false;}
}
window.addEventListener('storage',event=>{
    if(event.key==='homestay-session-ended'&&event.newValue)closePrivateWorkspace();
});
window.addEventListener('pagehide',()=>{privateWorkspacePageActive=false;hidePrivateWorkspace();});
window.addEventListener('pageshow',event=>{
    privateWorkspacePageActive=true;
    if(event.persisted)recheckPrivateWorkspace();
});
window.addEventListener('focus',recheckPrivateWorkspace);
document.addEventListener('visibilitychange',()=>{if(document.hidden)hidePrivateWorkspace();else recheckPrivateWorkspace();});
