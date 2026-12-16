#!/usr/bin/env python3
"""Exercise admin operational exceptions in the disposable browser fixture only."""
from pathlib import Path
import json
from playwright.sync_api import sync_playwright, expect
BASE='http://127.0.0.1:18081'
OUT=Path(__file__).resolve().parents[1]/'backend/target/phase13/ui'
with sync_playwright() as p:
    browser=p.chromium.launch(channel='chrome',headless=True)
    context=browser.new_context(viewport={'width':390,'height':844})
    csrf=context.request.get(BASE+'/api/auth/csrf').json()
    assert context.request.post(BASE+'/api/auth/login',data={'username':'admin','password':'RoomSearchTest@123'},headers={csrf['headerName']:csrf['token']}).ok
    csrf=context.request.get(BASE+'/api/auth/csrf').json()
    def post(path,body):
        r=context.request.post(BASE+path,data=body,headers={csrf['headerName']:csrf['token']})
        assert r.ok,r.text()
        return r.json()
    for room in [1,2,8]:
        post('/api/rooms/'+str(room)+'/housekeeping',{'status':'Ready','expectedRevision':0,'reason':'Physical inspection of test fixture only'})
    booking=post('/api/bookings',{'billingUnit':'Hour','customerId':1,'roomId':8,'checkinAt':'2031-01-15T11:00','checkoutAt':'2031-01-15T13:00'})['bookingId']
    page=context.new_page();errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    def open_panel(room):
        page.goto(BASE+'/pages/operations.html')
        page.locator('#operations-bookings article').filter(has=page.get_by_role('heading',name=f'BK{booking} · {room}',exact=True)).get_by_role('button',name='Ngoại lệ / lịch sử lưu trú').click()
    def consent(reason):
        page.get_by_label('Lý do và nội dung đã trao đổi với khách').fill(reason)
        page.get_by_label('Khách đã đồng ý thao tác này, giữ nguyên giá và giờ trả đã chốt.').check()
    page.goto(BASE+f'/pages/operations.html?arrival={booking}')
    page.get_by_label('Số người ở',exact=True).fill('2')
    page.get_by_label('Tôi đã đối chiếu hồ sơ với khách').check()
    page.get_by_role('button',name='Lưu xác nhận người ở').click()
    expect(page.get_by_text('Hồ sơ người ở: Đã đối chiếu')).to_be_visible()
    open_panel('GS-LATE');consent('Khách đồng ý nhận sớm và giữ nguyên giá cùng giờ trả')
    page.get_by_role('button',name='Xác nhận nhận sớm',exact=True).click()
    expect(page.get_by_role('heading',name='Nhận phòng sớm',exact=True)).to_be_visible()
    assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
    page.screenshot(path=str(OUT/'operations-early-390.png'),full_page=True)
    open_panel('GS-LATE')
    target=page.get_by_label('Phòng đích đã kiểm tra')
    # Room 1 is held by Alice during this stay. Room 2 is available.
    expect(target.locator('option[value="1"]')).to_have_count(0)
    target.select_option('2')
    page.get_by_label('Số khách đã xác nhận').fill('2')
    consent('Khách đồng ý đổi phòng và giữ nguyên giá cùng giờ trả')
    page.get_by_role('button',name='Xác nhận chuyển phòng',exact=True).click()
    expect(page.get_by_role('heading',name='Chuyển phòng',exact=True)).to_be_visible()
    expect(page.locator('#operations-bookings').get_by_role('heading',name=f'BK{booking} · GS-B',exact=True)).to_be_visible()
    assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
    page.screenshot(path=str(OUT/'operations-move-390.png'),full_page=True)
    assert not errors,errors
    (OUT/'stay-operations-results.json').write_text(json.dumps({'earlyCheckin':True,'roomMove':True,'mobileNoOverflow':True,'errors':errors}))
    print('PASS real Chrome forms: early check-in, room move, audit history and mobile layout')
    browser.close()
