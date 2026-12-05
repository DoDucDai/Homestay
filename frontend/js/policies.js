async function loadPublicBookingTerms() {
    const roots=['public-booking-terms','booking-terms-dialog-content'].map(id=>document.getElementById(id));
    try {
        const terms=await responseJson(await fetch(API_BASE+'/public/rooms/booking-terms',{cache:'no-store'}));
        for(const root of roots)root.replaceChildren(...['cancellation','deposit','noShow'].map(key=>textNode('p',terms[key])));
    } catch {
        for(const root of roots)root.replaceChildren(textNode('p','Chưa tải được điều khoản đặt phòng.'),
            actionButton('Thử lại','btn btn-secondary',loadPublicBookingTerms));
    }
}
document.getElementById('booking-terms-open').addEventListener('click',()=>document.getElementById('booking-terms-dialog').showModal());
loadPublicBookingTerms();
