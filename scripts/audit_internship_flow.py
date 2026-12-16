#!/usr/bin/env python3
"""Run both presentation scenarios in Chrome on a fresh five-room demo."""
import argparse
from collections import Counter
from datetime import datetime, timedelta
from pathlib import Path
from urllib.parse import urlparse, parse_qs
from zoneinfo import ZoneInfo
import json
from playwright.sync_api import sync_playwright, expect

BASE = 'http://127.0.0.1:18082'
OUT = Path(__file__).resolve().parents[1] / 'backend/target/phase13/demo'
OUT.mkdir(parents=True, exist_ok=True)


def login(browser, user, width):
    ctx = browser.new_context(viewport={'width': width, 'height': 900}, timezone_id='Asia/Ho_Chi_Minh')
    page = ctx.new_page()
    page.goto(BASE + '/pages/login.html')
    page.locator('#username').fill(user)
    page.locator('#password').fill('123456' if user in {'admin','khach'} else 'RoomSearchTest@123')
    page.locator('#login-form [type=submit]').click()
    page.wait_for_url(lambda url: '/login.html' not in url)
    return page


def navigate(page, target):
    page.goto(BASE + '/pages/' + target)


def simulate(page, amount=None):
    page.locator('select[name=method]').select_option('Simulator')
    if amount:
        page.locator('select[name=purpose]').select_option('Deposit')
        page.locator('input[name=amount]').fill(str(amount))
    page.get_by_role('button', name='Tạo yêu cầu thanh toán', exact=True).click()
    with page.expect_response(lambda r: '/api/simulator/bookings/' in r.url and r.request.method == 'POST') as done:
        page.get_by_role('button', name='Giả lập thành công', exact=True).click()
    assert done.value.ok, done.value.text()
    expect(page.get_by_role('heading', name='Phiếu thu', exact=False).first).to_be_visible()


def check_layout(page, name):
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth'), name
    page.screenshot(path=str(OUT / (name + '.png')),full_page=True)


def verify_seed(page):
    rooms=page.request.get(BASE+'/api/public/rooms').json()
    properties=page.request.get(BASE+'/api/public/properties').json()
    bookings=page.request.get(BASE+'/api/bookings').json()
    board=page.request.get(BASE+'/api/operations').json()
    states=dict(Counter(b['status'] for b in bookings))
    cleaning=dict(Counter(r['housekeepingStatus'] for r in board['rooms']))
    assert len(properties)==1 and properties[0]['propertyName']=='Nhà Mộc · DEMO', properties
    assert {r['roomCode'] for r in rooms}=={f'DEMO-0{i}' for i in range(1,6)}
    assert states=={'PendingPayment':1,'CheckedIn':1,'CheckedOut':1},states
    assert cleaning=={'Ready':4,'Dirty':1},cleaning
    seed={'properties':1,'rooms':len(rooms),'bookings':states,'housekeeping':cleaning}
    print('PASS seed:',json.dumps(seed),flush=True)
    return seed


def run(seed_only=False):
    with sync_playwright() as p:
        browser = p.chromium.launch(channel='chrome',headless=True)
        guest, staff, other = login(browser,'alice',390), login(browser,'admin',1440), login(browser,'bob',390)
        seed=verify_seed(staff)
        if seed_only:
            (OUT/'reset.json').write_text(json.dumps(seed,indent=2))
            browser.close()
            return
        errors=[]
        for page in (guest,staff,other):
            page.on('pageerror', lambda err: errors.append(str(err)))
        navigate(guest,'explore.html')
        guest.locator('#room-search-mode').select_option('Hour')
        guest.locator('#room-search-now').check()
        guest.locator('#room-search-guests').fill('2')
        guest.locator('#room-search-submit').click()
        expect(guest.locator('#room-search-status')).to_contain_text('Đã kiểm tra')
        guest.get_by_role('link',name='Phòng Vườn',exact=True).click()
        expect(guest.locator('#reservation-estimate')).to_be_visible()
        guest.locator('#guest-quote-create').click()
        expect(guest.locator('#guest-quote-content')).to_contain_text('Tổng cả kỳ')
        guest.locator('#guest-confirm-name').fill('An Demo')
        guest.locator('#guest-confirm-phone').fill('0900000001')
        guest.locator('#guest-quote-ack').check()
        guest.locator('#guest-confirm-submit').click()
        expect(guest.get_by_role('heading',name='Đặt phòng thành công',exact=True)).to_be_visible()
        online = int(parse_qs(urlparse(guest.url).query)['booking'][0])
        expect(guest.get_by_role('link',name='Xem phiếu thu giả lập',exact=True)).to_be_visible()
        check_layout(guest,'a-paid-390')
        navigate(other,'guest-bookings.html?booking='+str(online))
        expect(other.locator('#guest-booking-detail')).to_contain_text('không',ignore_case=True)
        assert other.request.get(BASE+f'/api/guest/bookings/{online}').status == 404
        navigate(staff,f'operations.html?arrival={online}')
        expect(staff.get_by_text('Hồ sơ người ở: Cần xác nhận',exact=True)).to_be_visible()
        staff.get_by_label('Hồ sơ người thực sự lưu trú').select_option('1')
        staff.get_by_label('Tôi đã đối chiếu hồ sơ với khách').check()
        staff.get_by_role('button',name='Lưu xác nhận người ở').press('Enter')
        expect(staff.get_by_text('Hồ sơ người ở: Đã đối chiếu')).to_be_visible()
        check_layout(staff,'a-arrival-1440')
        staff.get_by_role('button',name='Nhận phòng ngay').click()
        with staff.expect_response(lambda r: f'/api/checkin/{online}' in r.url and r.request.method=='PUT') as response:
            staff.get_by_role('button',name='Đồng ý',exact=True).click()
        assert response.value.ok, response.value.text()
        navigate(guest,f'guest-bookings.html?booking={online}')
        guest.get_by_text('Gia hạn giờ / thêm đêm',exact=True).click()
        extension=guest.locator('[name=extendEnd]')
        new_end=datetime.fromisoformat(extension.input_value())+timedelta(hours=1)
        extension.fill(new_end.isoformat(timespec='minutes'))
        guest.get_by_role('button',name='Xem giá gia hạn').click()
        with guest.expect_response(lambda r: r.url.endswith('/extend') and r.request.method=='POST') as extended:
            guest.get_by_role('button',name='Tôi đồng ý giá và xác nhận gia hạn').click()
        assert extended.value.ok,extended.value.text()
        navigate(staff,f'checkout.html?bookingId={online}')
        staff.locator('#add-service-btn').click()
        staff.locator('#service-select').select_option('1')
        staff.locator('#service-save-btn').click()
        expect(staff.locator('#checkout-balance')).to_contain_text('Còn phải thu theo bảng kê 110.000 VNĐ')
        expect(staff.locator('#checkout-confirm-btn')).to_be_disabled()
        navigate(guest,f'guest-bookings.html?booking={online}')
        simulate(guest)
        navigate(staff,f'checkout.html?bookingId={online}')
        staff.locator('#checkout-confirm-btn').click()
        with staff.expect_response(lambda r: f'/api/checkout/{online}' in r.url and r.request.method=='POST') as response:
            staff.get_by_role('button',name='Đồng ý',exact=True).click()
        assert response.value.ok,response.value.text()
        statement=response.value.json()['paymentId']
        navigate(guest,f'documents.html?statement={statement}')
        expect(guest.get_by_role('heading',name='Bảng kê lưu trú')).to_be_visible()
        check_layout(guest,'a-statement-390')
        navigate(staff,'operations.html')
        for transition in ('Bắt đầu dọn','Đã kiểm tra, sẵn sàng giao phòng'):
            room=staff.locator('#operations-rooms article').filter(has=staff.get_by_role('heading',name='DEMO-01',exact=True))
            room.locator('summary').click()
            room.locator('select').select_option(label=transition)
            room.locator('[name=reason]').fill('Đã kiểm tra phòng DEMO')
            with staff.expect_response(lambda r: '/rooms/1/housekeeping' in r.url and r.request.method=='POST') as response:
                room.get_by_role('button',name='Lưu trạng thái phòng').click()
            assert response.value.ok,response.value.text()
            expect(room.locator('details')).not_to_have_attribute('open','')
        print('PASS A: guest UI search, quote, hold, simulator, verification, extension, service, settlement, statement and cleaning',flush=True)
        navigate(staff,'bookings.html')
        staff.get_by_role('button',name='+ Đặt phòng',exact=True).click()
        staff.locator('#booking-hour-switch').click()
        staff.locator('#hourly-now').check()
        staff.locator('#hourly-room').select_option('2')
        staff.locator('#hourly-customer').select_option('2')
        with staff.expect_response(lambda r: r.url.endswith('/api/bookings') and r.request.method=='POST') as response:
            staff.locator('#hourly-save').click()
        assert response.value.ok,response.value.text()
        walkin=response.value.json()['bookingId']
        navigate(staff,f'payments.html?booking={walkin}')
        simulate(staff,50000)
        navigate(staff,f'operations.html?arrival={walkin}')
        staff.get_by_text('Hủy theo thỏa thuận tại quầy',exact=True).click()
        staff.get_by_label('Phí hủy đã thỏa thuận (VNĐ)').fill('20000')
        staff.get_by_label('Lý do hủy',exact=True).fill('Khách DEMO đồng ý đổi kế hoạch')
        staff.get_by_label('Khách đã đồng ý phí và số tiền dự kiến hoàn').check()
        staff.get_by_role('button',name='Hủy đơn tại quầy').press('Enter')
        staff.get_by_role('link',name='Xử lý yêu cầu hoàn trong sổ tiền').click()
        expect(staff.get_by_text('Đang chờ hoàn — chưa hoàn tiền')).to_be_visible()
        staff.locator('[name=refundNote]').fill('Đã hoàn DEMO 30.000 đồng')
        staff.get_by_role('button',name='Lưu kết quả hoàn tiền').click()
        entry=staff.locator('article').filter(has=staff.get_by_role('heading',name='Phiếu hoàn 30.000 VNĐ',exact=True))
        entry.get_by_role('link',name='Xem chứng từ').click()
        expect(staff.get_by_role('heading',name='Xác nhận hoàn tiền')).to_be_visible()
        navigate(staff,'statistics.html')
        staff.get_by_text('Chi phí và báo cáo theo tháng & năm',exact=True).click()
        staff.get_by_text('Sổ tiền tổng hợp cả giao dịch thử và phí hủy',exact=True).click()
        staff.get_by_role('button',name='Xem tháng',exact=True).click()
        report=staff.locator('#cashflow-summary')
        expect(report).to_contain_text('Hoàn: 30.000')
        expect(report).to_contain_text('Phí hủy đã thỏa thuận: 20.000')
        when=datetime.now(ZoneInfo('Asia/Ho_Chi_Minh'))
        totals=staff.request.get(BASE+f'/api/statistics/cashflow?month={when.month}&year={when.year}&propertyId=1').json()
        assert totals=={'received':'460000','refunded':'30000','net':'430000','fees':'20000','noShowFees':'0'},totals
        check_layout(staff,'b-cashflow-1440')
        assert not errors,errors
        (OUT/'acceptance.json').write_text(json.dumps({'browser':browser.version,'roles':['alice','bob','admin'],'viewports':[390,1440],'online':online,'walkin':walkin,'statement':statement,'cashflow':totals,'errors':errors},indent=2))
        print('PASS B: booking at desk, deposit, agreed fee, pending refund, receipt and exact monthly totals',flush=True)
        browser.close()


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check-seed',action='store_true',help='Read the initial room and booking states only')
    run(parser.parse_args().check_seed)
