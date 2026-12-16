const siteHeader = document.querySelector('[data-site-header]');
if (siteHeader) {
    siteHeader.innerHTML = `
        <a class="stay-brand" href="landing.html" aria-label="Homestay, trang chủ">
            <span class="stay-brand-mark"><img src="../css/images/homestay-logo.svg" alt="" width="32" height="32"></span>
            <span>Homestay<span class="stay-brand-tag">A LITTLE TIME FOR YOURSELF</span></span>
        </a>
        <nav class="stay-top-nav" aria-label="Điều hướng chính">
            <a href="landing.html">Trang chủ</a>
            <a href="explore.html">Khám phá phòng</a>
            <a href="reserve.html" data-booking-entry>Đặt phòng</a>
            <a href="guest-bookings.html" data-guest-bookings-link hidden>Đặt phòng của tôi</a>
            <a href="policies.html">Bảo mật &amp; điều khoản</a>
            <a href="assistant.html">Trợ lý AI</a>
            <a href="support.html">Trợ giúp</a>
        </nav>
        <div id="public-account" aria-busy="true"><a class="stay-button stay-button-gold" href="login.html">Đăng nhập</a></div>`;

    const page = window.location.pathname.split('/').at(-1);
    const currentLink = siteHeader.querySelector(`nav a[href="${CSS.escape(page)}"]`);
    currentLink?.setAttribute('aria-current', 'page');
    if (['guest-services.html', 'documents.html'].includes(page)) {
        siteHeader.querySelector('[data-guest-bookings-link]').setAttribute('aria-current', 'location');
    }
}
