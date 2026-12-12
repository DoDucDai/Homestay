#!/usr/bin/env python3
"""Check the guest wallet, desk, stock and revenue panels on a disposable lifecycle preview."""
import csv
import json
from pathlib import Path

from playwright.sync_api import expect, sync_playwright
from test_booking_plan_browser import BASE, ROOT, login

OUT = ROOT / 'backend/target/phase13/ui'
SIZES = [(360, 800), (390, 844), (768, 1024), (1440, 960)]


def expand(page, title, loaded):
    summary = page.locator('#stay-panels > details > summary').filter(has_text=title)
    summary.focus()
    summary.press('Enter')
    panel = summary.locator('..')
    expect(panel.get_by_text(loaded, exact=True).first).to_be_visible()
    expect(panel.locator('.tools-alert').first).to_be_empty()
    return panel


def capture(page, name, evidence):
    page.wait_for_function("document.fonts.status==='loaded'")
    root = page.locator('#stay-panels')
    for width, height in SIZES:
        page.set_viewport_size({'width': width, 'height': height})
        root.scroll_into_view_if_needed()
        overflow = root.evaluate("""root => {
            const issues = [];
            if (document.documentElement.scrollWidth > innerWidth) issues.push('page');
            for (const element of root.querySelectorAll('summary, input, select, textarea, button, meter')) {
                const rect = element.getBoundingClientRect();
                if (rect.width && (rect.left < -1 || rect.right > innerWidth + 1)) issues.push(element.tagName);
            }
            return issues;
        }""")
        assert not overflow, (name, width, overflow)
        root.screenshot(path=str(OUT / f'upgrade-{name}-{width}.png'))
        evidence.append({'page': name, 'width': width, 'overflow': overflow})


def report(page):
    panel = expand(page, 'Công suất, khách quay lại và dự báo', 'Công suất qua đêm')
    panel.get_by_label('Kỳ đối chiếu và dự báo').select_option('30')
    export = panel.get_by_role('button', name='Xuất CSV phân tích')
    expect(export).to_have_count(0)
    with page.expect_response(lambda r: '/api/admin/plus/insights?' in r.url and 'days=30' in r.url) as result:
        panel.get_by_role('button', name='Xem phân tích').click()
    assert result.value.ok
    data = result.value.json()
    panel.get_by_text('Khung giờ chưa có đơn xác nhận', exact=True).click()
    expect(panel.locator('meter')).to_have_count(24)
    with page.expect_download() as download:
        export.click()
    with download.value.path().open(encoding='utf-8-sig', newline='') as stream:
        rows = dict(csv.reader(stream))
    assert rows['Số ngày mỗi kỳ'] == '30'
    assert int(rows['Thu ròng']) == data['net']
    assert int(rows['Đêm đã bán']) == data['sold']
    assert int(rows['Đêm mở bán']) == data['capacity']
    for hour, occupied in enumerate(data['occupied']):
        assert int(rows[f'{hour}h · phút phòng còn lại']) == max(0, data['capacity'] * 60 - occupied)
    for unit in data['units']:
        assert int(rows[unit['unit'] + ' đã xác nhận']) == unit['confirmed']
    expand(page, 'Đề xuất giá qua đêm', 'Xem đề xuất')


def main():
    ready = OUT / 'ready'
    if not ready.is_file() or ready.read_text().strip() != BASE or (OUT / 'stop').exists():
        raise SystemExit('Cần chạy scripts/preview_lifecycle.py với cơ sở dữ liệu thử nghiệm trước.')
    evidence, errors = [], []
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel='chrome', headless=True)
        try:
            for actor, pages in [('alice', ['account']), ('admin', ['operations', 'vouchers', 'statistics'])]:
                context = browser.new_context(locale='vi-VN', timezone_id='Asia/Ho_Chi_Minh')
                login(context, actor)
                page = context.new_page()
                page.on('pageerror', lambda error: errors.append(str(error)))
                for name in pages:
                    page.goto(f'{BASE}/pages/{name}.html?property=43', wait_until='networkidle')
                    if name == 'account':
                        expand(page, 'Điểm thưởng và mã ưu đãi của tôi', 'Điểm khả dụng')
                    elif name == 'operations':
                        expand(page, 'Yêu cầu của khách và sự cố phòng', 'Ghi nhận sự cố tại cơ sở')
                        expand(page, 'Kho vật tư và tài sản theo phòng', 'Tài sản tại cơ sở')
                    elif name == 'vouchers':
                        expand(page, 'Chính sách khách hàng thân thiết', 'Lưu chính sách')
                    else:
                        report(page)
                    capture(page, name, evidence)
                context.close()
            assert not errors, errors
            (OUT / 'upgrade-browser.json').write_text(json.dumps({'chrome': browser.version, 'layouts': evidence}, indent=2))
            print(f'PASS {len(evidence)} layouts and 30-day CSV reconciliation')
        finally:
            browser.close()


if __name__ == '__main__':
    main()
