#!/usr/bin/env python3
"""Verify the booking plan in Chrome against preview_lifecycle.py --skip-build."""
import argparse
from collections import defaultdict
from contextlib import contextmanager
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import mimetypes
from pathlib import Path
from threading import Thread
from urllib.parse import parse_qs, urlsplit
from urllib.request import urlopen
from zipfile import ZipFile

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'backend/target/booking-plan'
BASE = 'http://127.0.0.1:18081'
WIDTHS = [320, 360, 390, 767, 768, 820, 1024, 1366, 1440]


def login(context, user):
    csrf = context.request.get(BASE + '/api/auth/csrf').json()
    response = context.request.post(BASE + '/api/auth/login', data={
        'username': user, 'password': 'RoomSearchTest@123',
    }, headers={csrf['headerName']: csrf['token']})
    assert response.ok, response.text()
    csrf = context.request.get(BASE + '/api/auth/csrf').json()
    return {csrf['headerName']: csrf['token']}


def go(page, path):
    page.goto(BASE + '/pages/' + path)


def room_link(page):
    return page.locator('#explore-grid article').filter(has_text='Room 101').get_by_role('heading').get_by_role('link')


def check_mobile_choices(page):
    page.set_viewport_size({'width': 390, 'height': 844})
    go(page, 'explore.html?billingUnit=Night&checkinDate=2031-01-21&checkoutDate=2031-01-22&guests=2&search=1')
    favorite = page.locator('#explore-grid [data-choice=favorite]').first
    expect(favorite).to_be_enabled()
    favorite.click()
    expect(favorite).to_have_attribute('aria-pressed', 'true')
    page.reload()
    expect(favorite).to_have_attribute('aria-pressed', 'true')
    favorite.click()
    expect(favorite).to_have_attribute('aria-pressed', 'false')
    choices = page.locator('#explore-grid [data-choice=compare]')
    choices.nth(0).click()
    choices.nth(1).click()
    page.locator('#compare-open').click()
    expect(page.locator('#compare-status')).to_contain_text('2 khách')
    expect(page.locator('#compare-result table')).to_be_visible()
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')


def night_search(page):
    go(page, 'explore.html')
    expect(page.locator('#room-search-amenity option[value=wifi]')).to_have_count(1)
    page.locator('#room-search-checkin-date').fill('2031-01-21')
    page.locator('#room-search-checkout-date').fill('2031-01-22')
    page.locator('#room-search-guests').fill('2')
    page.locator('#room-search-filters summary').click()
    page.locator('#explore-search').fill('Room 101')
    page.locator('#explore-type').select_option('Family')
    page.locator('#explore-sort').select_option('price-up')
    page.locator('#room-search-amenity').select_option('wifi')
    page.locator('#room-search-min').fill('100000')
    page.locator('#room-search-submit').click()
    expect(room_link(page)).to_be_visible()
    expect(page.locator('#explore-count')).to_contain_text('1 / 1')
    expect(page.locator('#explore-count')).to_be_focused()
    assert 0 <= page.locator('#explore-count').bounding_box()['y'] < 844
    room_link(page).click()
    expect(page.locator('#reservation-estimate')).to_be_visible()
    expect(page.locator('#reservation-grand-total')).to_have_text(page.locator('#explore-detail-estimate').inner_text())
    return page.url.split('?')[1]


def screenshot(page, name, width):
    page.wait_for_function("document.fonts.status==='loaded'")
    primary_image=page.locator('.room-photo-frame img, #explore-grid .room-photo img').first
    if primary_image.count():
        primary_image.evaluate("(image) => image.decode()")
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'), (name, width)
    page.screenshot(path=str(OUT / f'{name}-{width}.png'), full_page=True)


def check_layouts(guest, staff, query):
    results = []
    for width in WIDTHS:
        for page in (guest, staff):
            page.set_viewport_size({'width': width, 'height': 844})
        go(guest, 'explore.html?' + query)
        expect(guest.locator('#room-search-choice')).to_contain_text('2 khách')
        expect(guest.locator('#guest-quote-create')).to_be_enabled()
        expect(guest.locator('.room-photo-frame img')).to_be_visible()
        screenshot(guest, 'chi-tiet-phong', width)
        title = guest.locator('#explore-room-title').bounding_box()
        info = guest.locator('.explore-detail-copy').bounding_box()
        cta = guest.locator('#guest-quote-create').bounding_box()
        assert title['height'] < 220 and info['width'] >= min(280, width - 60), (width, title, info)
        if width <= 960:
            assert 0 <= cta['y'] and cta['y'] + cta['height'] <= 844, (width, cta)
        else:
            estimate = guest.locator('#reservation-estimate').bounding_box()
            assert cta['y'] >= estimate['y'] + estimate['height'], (width, cta, estimate)
        results.append({'width': width, 'infoWidth': round(info['width']), 'quoteTop': round(cta['y'])})
        guest.locator('#explore-back-link').click()
        expect(room_link(guest)).to_be_visible()
        expect(guest.locator('#room-search-guests')).to_have_value('2')
        screenshot(guest, 'tim-phong', width)
        go(staff, 'operations.html')
        expect(staff.locator('#operations-status')).to_have_text('Đã tải công việc.')
        screenshot(staff, 'van-hanh', width)
    return results


def check_guest_flow(guest, staff, headers, query):
    guest.set_viewport_size({'width':390,'height':844})
    go(guest,'explore.html?' + query)
    guest.locator('#room-search-edit > summary').click()
    guest.locator('#room-search-mode').select_option('Hour')
    guest.locator('#room-search-start').fill('2031-01-15T13:00')
    guest.locator('#room-search-end').fill('2031-01-15T15:00')
    guest.locator('#room-search-submit').click()
    expect(guest.locator('#room-search-edit')).not_to_have_attribute('open','')
    expect(guest.locator('#room-search-choice')).to_contain_text('Theo giờ')
    expect(guest.locator('#explore-detail-estimate')).to_contain_text('160.000')
    guest.locator('#explore-back-link').click()
    expect(room_link(guest)).to_be_visible()
    expect(guest.locator('#room-search-amenity')).to_have_value('wifi')
    expect(guest.locator('#explore-type')).to_have_value('Family')
    expect(guest.locator('#explore-sort')).to_have_value('price-up')
    expect(guest.locator('#room-search-start')).to_have_value('2031-01-15T13:00')
    guest.locator('#room-search-guests').fill('20')
    guest.locator('#room-search-submit').click()
    expect(guest.locator('#explore-grid')).to_contain_text('Không tìm thấy phòng phù hợp')

    go(guest,'explore.html?' + query)
    room = int(parse_qs(query)['room'][0])
    details = staff.request.get(BASE + f'/api/public/rooms/{room}').json()
    terms = staff.request.get(BASE + '/api/public/rooms/booking-terms').json()
    guest.locator('#guest-quote-create').click()
    expect(guest.locator('#guest-quote-content')).to_contain_text(terms['cancellation'])
    guest.locator('#guest-quote-ack').check()
    guest.locator('#guest-quote-review').click()
    expect(guest.locator('#guest-quote-status')).to_contain_text('Giá và lựa chọn còn phù hợp')
    expect(guest.locator('#guest-quote-ack')).to_be_checked()

    price = 473000
    update = staff.request.put(BASE + f'/api/rooms/{room}', headers=headers, data={
        'roomName': details['roomName'], 'roomType': details['roomType'], 'price': price,
    })
    assert update.ok, update.text()
    guest.locator('#guest-quote-review').click()
    expect(guest.locator('#guest-quote-status')).to_contain_text('473.000')
    expect(guest.locator('#guest-quote-ack')).not_to_be_checked()
    guest.locator('#explore-back-link').click()
    expect(guest.locator('#explore-grid article').filter(has_text='Room 101')).to_contain_text('473.000')
    room_link(guest).click()
    expect(guest.locator('#explore-night-price')).to_contain_text('473.000')
    guest.locator('#guest-quote-create').click()
    expect(guest.locator('#guest-quote-content')).to_contain_text('473.000')
    me = guest.request.get(BASE + '/api/auth/me').json()['user']
    expect(guest.locator('#guest-confirm-name')).to_have_value(me['fullName'])
    expect(guest.locator('#guest-confirm-hint')).to_be_visible()
    guest.locator('#guest-quote-ack').check()
    guest.locator('#guest-confirm-name').fill('  ')
    guest.locator('#guest-confirm-phone').fill('123')
    guest.locator('#guest-confirm-email').fill('sai')
    guest.locator('#guest-confirm-submit').click()
    expect(guest.locator('#guest-confirm-errors')).to_contain_text('3 mục')
    expect(guest.locator('#guest-confirm-name')).to_be_focused()
    expect(guest.locator('#guest-confirm-phone-error')).to_be_visible()
    guest.locator('#guest-confirm-email').fill('')
    expect(guest.locator('#guest-confirm-email-error')).to_be_hidden()
    guest.locator('#guest-confirm-name').fill('Khách nghiệm thu')
    guest.locator('#guest-confirm-phone').fill('0900000001')
    expect(guest.locator('#guest-confirm-errors')).to_be_hidden()
    def use_unpaid_flow(route):
        response = route.fetch()
        route.fulfill(response=response, json={**response.json(), 'simulatorEnabled':False})
    ledger_pattern = '**/api/guest/bookings/*/ledger'
    guest.route(ledger_pattern, use_unpaid_flow)
    try:
        guest.locator('#guest-confirm-submit').click()
        guest.get_by_role('link',name='Thanh toán và quản lý đặt phòng').click()
    finally:
        guest.unroute(ledger_pattern, use_unpaid_flow)
    guest.get_by_text('Điều khoản đã chấp thuận',exact=True).click()
    expect(guest.locator('.work-booking-terms')).to_contain_text(terms['cancellation'])
    guest.get_by_role('button',name='Hủy giữ chỗ chưa thanh toán').click()
    guest.get_by_role('button',name='Đồng ý',exact=True).click()
    expect(guest.locator('#guest-booking-detail')).to_contain_text('Đã hủy')
    go(guest,'policies.html')
    expect(guest.locator('#public-booking-terms')).to_contain_text(terms['cancellation'])

    go(guest,'explore.html?' + query)
    guest.locator('#guest-quote-create').click()
    expect(guest.locator('#guest-quote-content')).to_contain_text('473.000')
    guest.clock.set_fixed_time(datetime(2031,1,15,3,11,tzinfo=timezone.utc))
    expect(guest.locator('#guest-quote-recovery')).to_be_visible()
    expect(guest.locator('#guest-confirm-submit')).to_be_disabled()


def check_gallery(browser, query):
    context = browser.new_context(viewport={'width':390,'height':844},locale='vi-VN')
    page = context.new_page()
    go(page,'explore.html?' + query)
    angle = page.get_by_role('button',name='Xem góc nhìn 1')
    angle.focus()
    angle.press('Enter')
    expect(angle).to_have_attribute('aria-pressed','true')
    expect(page.locator('.room-photo-frame img')).to_have_attribute('src','../css/images/rooms/scenes/101-angle-1.webp')
    expect(page.locator('.room-photo-unavailable')).to_be_hidden()
    # A broken scene falls back to the poster. Only report failure if both are missing.
    context.route('**/scenes/101-*.webp',lambda route: route.abort())
    page.reload()
    poster = page.locator('.room-photo-frame img')
    expect(poster).to_have_attribute('src','../css/images/rooms/room-101.webp')
    poster.evaluate('(image) => image.decode()')
    expect(page.locator('.room-photo-unavailable')).to_be_hidden()
    context.route('**/rooms/room-101.webp',lambda route: route.abort())
    page.reload()
    expect(page.locator('.room-photo-unavailable')).to_be_visible()
    context.close()


def check_staff_flow(staff):
    go(staff,'operations.html')
    status = staff.locator('#operations-status')
    expect(status).to_have_text('Đã tải công việc.')
    staff.get_by_role('button', name='Trả hôm nay', exact=True).click()
    expect(status).to_have_text('Đã tải công việc.')
    expect(staff.locator('#operations-bookings').get_by_role('link',name='Trả phòng')).to_be_visible()
    staff.get_by_role('button', name='Quá hạn nhận', exact=True).click()
    expect(status).to_have_text('Đã tải công việc.')
    booking = staff.locator('#operations-bookings article').filter(has_text='Room 101')
    expect(booking).to_be_visible()
    booking.get_by_text('Ghi nhận khách không đến',exact=True).click()
    booking.get_by_label('Lý do đóng đơn').fill('Lễ tân đã kiểm tra và khách không tới')
    booking.get_by_role('button',name='Xác nhận khách không đến').click()
    staff.get_by_role('link',name='Mở sổ tiền').click()
    expect(staff.get_by_role('heading',name='Khách không đến',exact=True)).to_be_visible()
    booking_id = int(parse_qs(urlsplit(staff.url).query)['booking'][0])
    go(staff,'operations.html')
    staff.get_by_role('button',name='Lịch sử đơn').click()
    staff.get_by_label('Mã đơn hoặc tên khách').fill(f'BK{booking_id}')
    staff.get_by_role('button',name='Tra cứu').click()
    expect(staff.locator('#operations-bookings article')).to_have_count(1)
    expect(staff.locator('#operations-bookings article')).to_contain_text('Khách không đến')


@contextmanager
def baseline_server(jar):
    with ZipFile(jar) as archive:
        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                path = urlsplit(self.path).path
                try:
                    if path.startswith('/api/'):
                        with urlopen(BASE+self.path,timeout=10) as response:
                            body, content_type = response.read(), response.headers['Content-Type']
                    else:
                        body=archive.read('BOOT-INF/classes/static'+path)
                        content_type=mimetypes.guess_type(path)[0] or 'application/octet-stream'
                except (KeyError, OSError):
                    self.send_error(404)
                    return
                self.send_response(200)
                self.send_header('Content-Type',content_type)
                self.send_header('Content-Length',str(len(body)))
                self.send_header('Cache-Control','no-store')
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *_):
                pass

        with ThreadingHTTPServer(('127.0.0.1',0),Handler) as server:
            worker=Thread(target=server.serve_forever,daemon=True)
            worker.start()
            try:
                yield f'http://127.0.0.1:{server.server_port}'
            finally:
                server.shutdown()
                worker.join()


def image_bytes(browser, origin, query):
    context=browser.new_context(viewport={'width':390,'height':844},locale='vi-VN',service_workers='block')
    context.route('**/*',lambda route: route.continue_() if route.request.url.startswith(origin+'/') else route.abort())
    page=context.new_page()
    page.goto(origin+'/pages/explore.html?'+query)
    expect(page.locator('#explore-room-title')).to_contain_text('Không gian hiện đại')
    page.wait_for_function("""performance.getEntriesByType('resource').some(item =>
        item.name.includes('/images/rooms/') && item.transferSize > 0)""")
    page.evaluate("""() => Promise.allSettled(
        Array.from(document.querySelectorAll('.room-photo-gallery img'), image => image.decode()))""")
    metrics=page.evaluate("""() => performance.getEntriesByType('resource').filter(
        item => item.name.includes('/images/rooms/') && item.encodedBodySize>0
    ).map(({name,encodedBodySize,transferSize})=>({file:name.split('/').pop(),encodedBodySize,transferSize}))""")
    context.close()
    assert metrics, origin
    return {'images':metrics,'encodedBodySize':sum(m['encodedBodySize'] for m in metrics),
            'transferSize':sum(m['transferSize'] for m in metrics)}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline-jar',type=Path,required=True)
    args=parser.parse_args()
    OUT.mkdir(parents=True,exist_ok=True)
    errors=defaultdict(list)
    with sync_playwright() as playwright:
        browser=playwright.chromium.launch(channel='chrome',headless=True)
        guest_context=browser.new_context(viewport={'width':390,'height':844},locale='vi-VN')
        staff_context=browser.new_context(viewport={'width':1440,'height':844},locale='vi-VN')
        login(guest_context,'alice')
        headers=login(staff_context,'admin')
        guest,staff=guest_context.new_page(),staff_context.new_page()
        for name,page in [('guest',guest),('staff',staff)]:
            page.on('pageerror',lambda error, key=name:errors[key].append(str(error)))

        check_mobile_choices(guest)
        query=night_search(guest)
        layouts=check_layouts(guest,staff,query)
        with baseline_server(args.baseline_jar) as baseline:
            before=image_bytes(browser,baseline,query)
            after=image_bytes(browser,BASE,query)
        assert after['encodedBodySize']<before['encodedBodySize'], (before,after)
        check_gallery(browser,query)
        check_guest_flow(guest,staff,headers,query)
        check_staff_flow(staff)
        assert not errors, errors
        evidence={'chrome':browser.version,'layouts':layouts,'imageBytes':{'viewport':[390,844],'cache':'cold','before':before,'after':after},
                  'tested':['mobile favorites and comparison','hour/night search with filters and back navigation','room quote review and price change','accepted policy and unpaid cancellation',
                            'quote expiry recovery','keyboard gallery with a missing image','no-show closure and lookup in history']}
        (OUT/'browser.json').write_text(json.dumps(evidence,ensure_ascii=False,indent=2)+'\n')
        print(json.dumps(evidence,ensure_ascii=False))
        browser.close()


if __name__=='__main__':
    main()
