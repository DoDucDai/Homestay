// Each rule reads the current fields, including dependent values such as matching passwords.
// Recheck touched fields together, but only move focus when the user tries to submit.
function formFeedback(summaryId, rules, onInput = () => {}) {
    const summary = document.getElementById(summaryId);
    const fields = Object.entries(rules).map(([id, validate]) => {
        const input = document.getElementById(id);
        const error = document.getElementById(id+'-error');
        connectFieldError(input, id+'-error');
        return {input, error, validate, touched:false};
    });
    let submitted = false;
    function refresh() {
        const invalid = [];
        for (const field of fields) {
            if (!field.touched && !submitted) continue;
            const message = field.validate(field.input.value, field.input);
            showFieldError(field.input, field.error, message);
            if (!message && field.input.value.trim() && field.touched) field.input.setAttribute('data-checked','true');
            if (message) invalid.push(field.input);
        }
        if (summary) {
            summary.hidden = !submitted || !invalid.length;
            const message = summary.hidden ? '' : 'Còn '+invalid.length+' mục cần kiểm tra.';
            if (summary.textContent !== message) summary.textContent = message;
        }
        return invalid;
    }
    for (const field of fields) {
        field.input.addEventListener('input', () => {
            onInput(field.input);
            refresh();
        });
        field.input.addEventListener('blur', event => {
            // Avoid moving a submit button between pointer-down and click.
            if (field.input.disabled || event?.relatedTarget?.matches?.('button[type="submit"], #guest-confirm-submit, #guest-quote-create')) return;
            field.touched = true;
            refresh();
        });
    }
    return {
        refresh,
        check() {
            submitted = true;
            const [first] = refresh();
            if (first) focusInvalidField(first);
            return !first;
        },
        reset() {
            submitted = false;
            for (const field of fields) {
                field.touched = false;
                showFieldError(field.input,field.error,'');
            }
            refresh();
        }
    };
}

function connectFieldError(input, id) {
    const descriptions = new Set((input.getAttribute('aria-describedby') || '').split(/\s+/).filter(Boolean));
    descriptions.add(id);
    input.setAttribute('aria-describedby',[...descriptions].join(' '));
}

function showFieldError(input, error, message) {
    input.setAttribute('aria-invalid',String(Boolean(message)));
    input.removeAttribute?.('data-checked');
    if (error.textContent !== (message || '')) error.textContent = message || '';
    error.hidden = !message;
}

function focusInvalidField(input) {
    for (let parent = input.parentElement; parent; parent = parent.parentElement) {
        if (parent.tagName === 'DETAILS') parent.open = true;
    }
    input.focus({preventScroll:true});
    input.scrollIntoView?.({block:'center',inline:'nearest'});
}

function contactNameError(value) {
    if (!value.trim()) return 'Nhập họ và tên.';
    return value.trim().length > 100 ? 'Họ và tên tối đa 100 ký tự.' : '';
}
function contactPhoneError(value) {
    if (!value.trim()) return 'Nhập số điện thoại.';
    return validAccountPhone(value.trim()) ? '' : 'Số điện thoại cần 10 chữ số, bắt đầu bằng 0.';
}
function accountEmailError(value) {
    if (!value.trim()) return 'Nhập địa chỉ email.';
    return validAccountEmail(value.trim()) ? '' : 'Nhập email hợp lệ, ví dụ ban@example.com.';
}
function accountPasswordErrorText(value) {
    if (!value) return 'Nhập mật khẩu.';
    return validAccountPassword(value) ? '' : 'Dùng 6–128 ký tự, có chữ hoa, chữ thường, số và ký tự đặc biệt.';
}
function passwordMatchError(value,id) {
    if (!value) return 'Nhập lại mật khẩu.';
    return value === document.getElementById(id).value ? '' : 'Mật khẩu nhập lại chưa khớp.';
}

function formStatus(target,message,isError=false) {
    target.textContent=message;
    if (isError) target.setAttribute('data-feedback','error');
    else target.removeAttribute('data-feedback');
}
