#!/usr/bin/env python3
"""Browser regressions against preview_lifecycle.py on port 18081."""
from contextlib import contextmanager
from importlib.util import module_from_spec, spec_from_file_location
import json
from pathlib import Path
from re import compile as pattern
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.parse import parse_qs, quote, urlsplit
from uuid import uuid4

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[1]
BASE = 'http://127.0.0.1:18081'
OUT = ROOT / 'backend/target/phase13/ui'
PASSWORD = 'RoomSearchTest@123'


def login(page, username, destination):
    page.goto(BASE + '/pages/login.html?next=' + quote(destination, safe=''))
    page.locator('#username').fill(username)
    page.locator('#password').fill(PASSWORD)
    page.locator('#login-submit').click()
    page.wait_for_url(BASE + destination)


def write(context, path, body, method='POST', key=None):
    csrf = context.request.get(BASE + '/api/auth/csrf').json()
    headers = {csrf['headerName']: csrf['token']}
    if key:
        headers['Idempotency-Key'] = key
    response = context.request.fetch(BASE + path, method=method, data=body, headers=headers)
    assert response.ok, response.text()
    return response.json()


@contextmanager
def support_fixture():
    spec = spec_from_file_location('isolated_mochi', ROOT / 'ai-rag/app/server.py')
    module = module_from_spec(spec)
    spec.loader.exec_module(module)
    with TemporaryDirectory(prefix='homestay-issue-support-') as directory:
        module.DB = Path(directory) / 'support.sqlite3'
        module.BACKEND = BASE
        module.initialize()
        with module.ThreadingHTTPServer(('127.0.0.1', 0), module.Handler) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                yield f'http://127.0.0.1:{server.server_port}/support'
            finally:
                server.shutdown()
                thread.join()


def test_support(guest):
    page = guest.new_page()
    keys, ticket_ids = [], []
    with support_fixture() as endpoint:
        def handle(route):
            headers = route.request.all_headers()
            response = guest.request.fetch(endpoint, method=route.request.method,
                data=route.request.post_data, headers={
                    name: headers[name] for name in
                    ('cookie', 'content-type', 'x-csrf-token', 'idempotency-key') if name in headers
                })
            assert response.ok, response.text()
            if route.request.method == 'POST':
                keys.append(headers.get('idempotency-key'))
                ticket_ids.append(response.json()['id'])
                if len(keys) == 1:
                    route.abort('connectionreset')
                    return
            route.fulfill(response=response)

        page.route('**/api/assistant/support', handle)
        url = BASE + '/pages/support.html#contact-request'
        for lost_response in (True, False):
            if lost_response:
                page.goto(url)
                page.locator('#help-search').fill('hoan tien')
                expect(page.locator('#help-questions')).to_contain_text('hoàn tiền')
                expect(page.locator('#help-empty')).to_be_hidden()
            else:
                page.reload()
            page.locator('#support-subject').fill('Kiểm tra gửi lại')
            page.locator('#support-message').fill('Phản hồi đầu tiên bị mất sau khi SQLite đã lưu.')
            submit = page.locator('#support-form button')
            submit.click()
            if lost_response:
                expect(page.locator('#support-status')).not_to_be_empty()
                expect(submit).to_be_enabled()
            else:
                expect(page.locator('#support-status')).to_contain_text('Đã gửi yêu cầu #1')
        assert len(keys) == 2 and keys[0] and keys[0] == keys[1] and ticket_ids == [1, 1]
        expect(page.locator('#support-tickets article')).to_have_count(1)
    page.close()


def test_pdf(page):
    amount = 999_999_999_999
    long_name = 'Dịch vụ dành cho kỳ nghỉ cuối tuần và đoàn gia đình ' * 5
    services = [{'serviceName': f'{i} {long_name}', 'quantity': 1,
                 'unitPrice': amount, 'totalPrice': amount} for i in range(28)]
    def fill_document(route):
        route.fulfill(json={'document': {'documentNumber': 'A4-FIXTURE', 'kind': 'StayStatement',
            'bookingId': 1, 'nights': 1, 'services': services, 'grandTotal': amount}})
    page.route('**/api/documents/statements/555', fill_document)
    page.goto(BASE + '/pages/documents.html?statement=555')
    expect(page.locator('#document-content h1')).to_have_text('Bảng kê lưu trú')
    path = OUT / 'a4-long-service.pdf'
    page.pdf(path=str(path), prefer_css_page_size=True)
    pages = subprocess.check_output(['pdftotext', '-layout', path, '-'], text=True).split('\f')
    pages = [content for content in pages if content.strip()]
    assert len(pages) > 1 and all('Thành tiền' in content for content in pages)
    assert sum('999.999.999.999 VNĐ' in line for content in pages for line in content.splitlines()) >= len(services)


def test_pager(page):
    customers = [{'customerId': i, 'fullName': f'Khách mẫu {i}', 'cccd': str(i).zfill(12), 'phone': '0900000001'}
                 for i in range(1, 22)]
    page.route('**/api/customers', lambda route: route.fulfill(json=customers))
    for width in (1440, 390):
        page.set_viewport_size({'width': width, 'height': 844})
        page.goto(BASE + '/pages/customers.html')
        next_page = page.locator('#pager-customers').get_by_role('button', name='Trang sau')
        next_page.scroll_into_view_if_needed()
        page.locator('.ai-mascot').wait_for()
        next_page.click(trial=True)
        page.screenshot(path=str(OUT / f'customer-pagination-{width}.png'))
        next_page.click()
        expect(page.locator('#pager-customers')).to_contain_text('Trang 2/2')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    page.unroute('**/api/customers')


def test_mochi(page):
    page.goto(BASE + '/pages/assistant.html')
    picker = page.locator('.ai-stay-picker')
    picker.locator('summary').click()
    picker.get_by_label('Ngày nhận').fill('2031-01-20')
    picker.get_by_label('Ngày trả').fill('2031-01-22')
    link = 'reserve.html?billingUnit=Night&checkinDate=2031-01-20&checkoutDate=2031-01-22&search=1'
    expect(page.locator('#ai-direct-booking')).to_be_visible()
    expect(page.locator('#ai-direct-booking')).to_have_attribute('href', pattern(link.replace('?', r'\?') + '$'))
    header_booking = page.locator('.stay-top-nav [data-booking-entry]')
    destination = urlsplit(header_booking.get_attribute('href'))
    assert destination.path.endswith('reserve.html')
    assert parse_qs(destination.query) == parse_qs(urlsplit(link).query)
    page.route('**/api/assistant/public-chat', lambda route: route.abort('timedout'))
    page.get_by_label('Tin nhắn cho Mochi').fill('Đặt phòng trực tiếp thế nào?')
    page.locator('.ai-send').click()
    fallback = page.locator('.ai-chat-status a')
    expect(fallback).to_have_attribute('href', link)
    fallback.click()
    page.wait_for_url(BASE + '/pages/' + link)
    expect(page.locator('#room-search-checkin-date')).to_have_value('2031-01-20')
    expect(page.locator('#room-search-checkout-date')).to_have_value('2031-01-22')


def test_calendar_and_desk(admin, page):
    def desk_booking(start, end):
        return write(admin, '/api/bookings', {'billingUnit': 'Hour',
            'customerId': 1, 'roomId': 8, 'checkinAt': start, 'checkoutAt': end})['bookingId']

    first = desk_booking('2031-01-20T10:00', '2031-01-20T12:00')
    second = desk_booking('2031-01-20T18:00', '2031-01-20T20:00')
    deposit_amount = 25000
    path = f'/api/bookings/{first}'
    original = admin.request.get(BASE + path + '/ledger').json()['total']
    new_end = '2031-01-20T14:00+07:00'
    extension = admin.request.get(BASE + path + '/extension-preview?checkoutAt=' + quote(new_end, safe='')).json()
    write(admin, path + '/extend', {'accepted': True, 'checkoutAt': new_end,
        'expectedStayRevision': extension['stayRevision'], 'expectedAmount': extension['extraAmount'],
        'reason': 'Kiểm tra tiền phòng sau khi gia hạn'})
    total = original + extension['extraAmount']
    deposit = write(admin, path + '/payment-intents', {'method': 'Cash', 'purpose': 'Deposit',
        'amount': deposit_amount, 'expectedTotal': total}, key=str(uuid4()))
    write(admin, path + '/payment-intents/' + deposit['intentId'] + '/confirm',
        {'receivedAmount': deposit_amount, 'reason': 'Khách thử đã cọc'})
    page.set_viewport_size({'width': 1440, 'height': 844})
    page.goto(BASE + '/pages/bookings.html?date=2031-01-20')
    chip = page.locator(f'[data-calendar-booking="{first}"]')
    expect(chip).to_be_visible()
    expect(page.locator(f'[data-calendar-booking="{second}"]')).to_be_visible()
    page.locator('#booking-search').fill('BK' + str(first))
    expect(page.locator('[data-calendar-booking]')).to_have_count(1)
    with page.expect_download() as exported:
        page.locator('#calendar-export').click()
    csv = Path(exported.value.path()).read_text(encoding='utf-8-sig')
    assert f'"BK{first}"' in csv and f'"BK{second}"' not in csv
    chip.click()
    total_text = f'{total:,}'.replace(',', '.') + ' VNĐ'
    expect(page.locator('.detail-cost strong')).to_have_text(total_text)
    expect(page.get_by_role('link', name='Chuẩn bị nhận phòng')).to_have_attribute('href', f'operations.html?arrival={first}')
    page.get_by_role('link', name='Hủy theo thỏa thuận tại quầy').click()
    panel = page.locator('#operations-desk')
    expect(panel).to_contain_text(f'BK{first}')
    panel.locator('input[name="fee"]').fill(str(deposit_amount))
    panel.locator('textarea[name="reason"]').fill('Khách đồng ý phí bằng khoản đã cọc trong fixture.')
    panel.locator('input[name="accepted"]').check()
    panel.get_by_role('button', name='Hủy đơn tại quầy').click()
    expect(panel).to_contain_text('Không phát sinh khoản hoàn')
    expect(panel.get_by_role('link', name='Xử lý yêu cầu hoàn trong sổ tiền')).to_have_count(0)
    night = write(admin, '/api/bookings', {'billingUnit': 'Night', 'customerId': 1,
        'roomId': 8, 'checkinDate': '2031-01-23', 'checkoutDate': '2031-01-24'})['bookingId']
    night_path = f'/api/bookings/{night}'
    saved = next(item for item in admin.request.get(BASE + '/api/bookings').json() if item['bookingId'] == night)
    original_night = admin.request.get(BASE + night_path + '/ledger').json()['total']
    night_end = '2031-01-25T' + saved['stayPolicy']['nightCheckout'] + '+07:00'
    extension = admin.request.get(BASE + night_path + '/extension-preview?checkoutAt=' + quote(night_end, safe='')).json()
    write(admin, night_path + '/extend', {'accepted': True, 'checkoutAt': night_end,
        'expectedStayRevision': extension['stayRevision'], 'expectedAmount': extension['extraAmount'],
        'reason': 'Kiểm tra gia hạn theo đêm'})
    page.goto(BASE + '/pages/bookings.html?date=2031-01-23')
    page.locator(f'[data-calendar-booking="{night}"]').click()
    night_total = original_night + extension['extraAmount']
    expect(page.locator('.detail-cost strong')).to_have_text(f'{night_total:,}'.replace(',', '.') + ' VNĐ')


def test_paid_hold(guest, admin, page):
    quote_data = write(guest, '/api/guest/quotes', {'roomId': 9, 'billingUnit': 'Hour',
        'checkinAt': '2031-01-23T13:00+07:00', 'checkoutAt': '2031-01-23T15:00+07:00',
        'guests': 2, 'services': []})
    held = write(guest, '/api/guest/bookings', {'quoteId': quote_data['quoteId'],
        'expectedVersion': quote_data['version'], 'acceptedTermsVersion': quote_data['terms']['version'],
        'acceptedTerms': True, 'contact': {'fullName': 'Khách kiểm thử', 'phone': '0900000001'}},
        key=str(uuid4()))
    booking = held['bookingId']
    page.goto(BASE + f'/pages/guest-bookings.html?booking={booking}')
    expect(page.locator('#guest-booking-detail')).to_contain_text('Hạn thanh toán')
    page.reload()
    expect(page.locator('#guest-booking-detail')).to_contain_text('Hạn thanh toán')
    cancel = page.get_by_role('button', name='Hủy giữ chỗ chưa thanh toán', exact=True)
    expect(cancel).to_be_visible()
    path = f'/api/bookings/{booking}'
    total = admin.request.get(BASE + path + '/ledger').json()['total']
    deposit = write(admin, path + '/payment-intents', {'method': 'Cash', 'purpose': 'Deposit',
        'amount': 25000, 'expectedTotal': total}, key=str(uuid4()))
    write(admin, path + '/payment-intents/' + deposit['intentId'] + '/confirm',
        {'receivedAmount': 25000, 'reason': 'Khách đã thanh toán một phần'})
    cancel.click()
    page.get_by_role('dialog').get_by_role('button', name='Đồng ý', exact=True).click()
    expect(page.locator('#guest-booking-detail')).to_contain_text('Liên hệ cơ sở để xử lý hủy và hoàn tiền')
    expect(cancel).to_have_count(0)
    page.reload()
    expect(page.locator('#guest-booking-detail')).to_contain_text('Liên hệ cơ sở để xử lý hủy và hoàn tiền')
    expect(cancel).to_have_count(0)


def assert_cross_tab_logout(context, origin, protected_pages):
    tabs = {}
    for route, selector in protected_pages.items():
        tab = context.new_page()
        tab.goto(BASE + route)
        expect(tab.locator(selector).first).to_be_visible()
        tab.evaluate("""selector => addEventListener('pagehide', () => {
            sessionStorage.setItem('cached-private-dom', String(!!document.querySelector(selector)));
        }, {once:true})""", selector)
        tabs[route] = tab
    support = context.new_page()
    support.goto(BASE + '/pages/support.html')
    expect(support.locator('#account-profile-link')).to_be_visible()
    origin.goto(BASE + '/pages/landing.html')
    origin.evaluate("apiPost('/auth/logout', {})")
    for route, tab in tabs.items():
        tab.wait_for_url(BASE + '/pages/login.html?next=' + quote(route, safe=''))
        assert tab.evaluate("sessionStorage.getItem('cached-private-dom')") == 'false'
        tab.close()
    expect(support.get_by_role('link', name='Đăng nhập', exact=True).first).to_be_visible()
    expect(support.locator('#account-profile-link')).to_have_count(0)
    support.close()


def test_cross_tab(guest, origin, admin, staff):
    assert_cross_tab_logout(admin, staff, {
        '/pages/customers.html': '#customers-tbody tr td',
        '/pages/checkout.html?bookingId=2': '#invoice-state',
    })
    assert_cross_tab_logout(guest, origin, {
        '/pages/guest-bookings.html?booking=2': '#guest-booking-detail h2',
        '/pages/documents.html?statement=1': '#document-content h1',
        '/pages/guest-services.html?booking=2': '#guest-stay-summary',
        '/pages/account.html': '#profile-name',
    })
    login(origin, 'alice', '/pages/guest-bookings.html?booking=2')
    tab = guest.new_page()
    tab.goto(BASE + '/pages/documents.html?statement=1')
    expect(tab.locator('#document-content h1')).to_be_visible()
    tab.bring_to_front()
    # API-context logout sends no storage event. A resumed page checks the cookie itself.
    write(guest, '/api/auth/logout', {})
    tab.evaluate("""() => {
        dispatchEvent(new Event('pagehide'));
        dispatchEvent(new PageTransitionEvent('pageshow', {persisted:true}));
    }""")
    tab.wait_for_url(pattern('/pages/login.html\\?next='))


def test_admin_property_navigation(admin, page):
    properties = admin.request.get(BASE + '/api/public/properties').json()
    first, second = [str(item['propertyId']) for item in properties[:2]]
    page.goto(BASE + '/pages/bookings.html?property=' + first)
    sidebar = page.locator('#app-sidebar')
    selector = sidebar.locator('#property-select')
    expect(selector).to_have_value(first)
    with page.expect_response(lambda response: urlsplit(response.url).path == '/api/operations') as read:
        sidebar.get_by_role('link', name='Vận hành phòng', exact=True).click()
    assert parse_qs(urlsplit(read.value.url).query)['propertyId'] == [first]
    expect(selector).to_have_value(first)
    sidebar.locator('.property-summary').click()
    selector.select_option(second)
    page.wait_for_url(pattern('property=' + second))
    sidebar.get_by_role('link', name='Lịch đặt phòng', exact=True).click()
    expect(selector).to_have_value(second)
    sidebar.get_by_role('link', name='Sổ thanh toán', exact=True).click()
    expect(sidebar.get_by_role('link', name='Trang chủ', exact=True)).to_be_visible()
    expect(selector).to_have_value(second)
    sidebar.locator('.property-summary').click()
    selector.select_option('all')
    page.wait_for_url(pattern('property=all'))


def main():
    assert (OUT / 'ready').read_text().strip() == BASE, 'Start the disposable browser fixture first.'
    with sync_playwright() as runtime:
        browser = runtime.chromium.launch(channel='chrome', headless=True)
        guest = browser.new_context(viewport={'width': 390, 'height': 844})
        admin = browser.new_context(viewport={'width': 1440, 'height': 844})
        page, staff = guest.new_page(), admin.new_page()
        login(page, 'alice', '/pages/guest-bookings.html?booking=2#detail')
        login(staff, 'admin', '/pages/payments.html?booking=2#ledger')
        test_admin_property_navigation(admin, staff)
        test_mochi(page)
        test_support(guest)
        test_pdf(page)
        test_pager(staff)
        test_calendar_and_desk(admin, staff)
        test_paid_hold(guest, admin, page)
        test_cross_tab(guest, page, admin, staff)
        browser.close()
    checked = ['login destination and role', 'admin property selection across calendar and operations',
               'Mochi handoff on timeout', 'support retry across reload',
               'multipage A4 print', 'customer pager at 1440 and 390 px',
               'calendar booking search and CSV, hourly and nightly extension prices, arrival link and zero refund',
               'hold expiry label on reload and partial-payment cancellation race',
               'logout across tabs and restored-page recheck']
    (OUT / 'issue-regressions-results.json').write_text(json.dumps({'passed': checked}, ensure_ascii=False, indent=2))
    print(json.dumps({'passed': checked}, ensure_ascii=False))


if __name__ == '__main__':
    main()
