const paymentBookingField=document.getElementById('payment-booking-id');let paymentPageView;
function openPaymentLedger(){const booking=Number(paymentBookingField.value);if(!Number.isSafeInteger(booking)||booking<=0)return;if(paymentPageView?.busy)return;const url=new URL(location.href);url.searchParams.set('booking',booking);history.replaceState(null,'',url);paymentPageView=new PaymentLedgerView(document.getElementById('payment-booking-ledger'),booking,true);paymentPageView.load();}
document.getElementById('payment-booking-form').addEventListener('submit',event=>{event.preventDefault();openPaymentLedger();});
paymentBookingField.value=new URLSearchParams(location.search).get('booking')||'';if(paymentBookingField.value)openPaymentLedger();
