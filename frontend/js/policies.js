async function loadPublicBookingTerms() {
    const root=document.getElementById('public-booking-terms');
    try {
        const terms=await responseJson(await fetch(API_BASE+'/public/rooms/booking-terms',{cache:'no-store'}));
        root.replaceChildren(...['cancellation','deposit','noShow'].map(key=>textNode('p',terms[key])));
    } catch {
        root.replaceChildren(textNode('p','Chưa tải được điều khoản đặt phòng.'),
            actionButton('Thử lại','btn btn-secondary',loadPublicBookingTerms));
    }
}
loadPublicBookingTerms();
