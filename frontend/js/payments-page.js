const paymentBookingField = document.getElementById('payment-booking-id');
const paymentError = document.getElementById('payment-booking-error');
const paymentLedger = document.getElementById('payment-booking-ledger');
let paymentPageView;

function openPaymentLedger() {
    if (paymentPageView?.busy) return;
    const digits = paymentBookingField.value.trim().match(/^(?:BK\s*#?\s*)?([1-9]\d*)$/i)?.[1];
    const booking = Number(digits);
    const valid = Number.isSafeInteger(booking) && booking <= 2147483647;
    paymentError.hidden = valid;
    paymentBookingField.setAttribute('aria-invalid', String(!valid));
    if (!valid) {
        paymentError.textContent = 'Nhập mã đặt phòng dạng BK123 hoặc 123.';
        paymentBookingField.focus();
        return;
    }
    const url = new URL(location.href);
    url.searchParams.set('booking', booking);
    history.replaceState(null, '', url);
    paymentBookingField.value = 'BK' + booking;
    paymentLedger.hidden = false;
    paymentPageView = new PaymentLedgerView(paymentLedger, booking, true);
    paymentPageView.load();
}

document.getElementById('payment-booking-form').addEventListener('submit', event => {
    event.preventDefault();
    if (currentUser?.role === 'admin') openPaymentLedger();
});

document.addEventListener('DOMContentLoaded', async () => {
    if ((await checkLogin())?.role !== 'admin') return;
    paymentBookingField.value = new URLSearchParams(location.search).get('booking') || '';
    if (paymentBookingField.value) openPaymentLedger();
});
