'use strict';

// These pure functions are also exercised directly by the offline Node tests.
function rmToSen(value) {
    const match = /^([0-9]+)(?:\.([0-9]{1,2}))?$/.exec(String(value).trim());
    if (!match) throw new Error('Price must be digits with at most two decimal places (for example 19.90).');
    const sen = BigInt(match[1]) * 100n + BigInt((match[2] || '').padEnd(2, '0'));
    if (sen < 1n || sen > 200000n) throw new Error('Price must be RM0.01 to RM2000.00.');
    return sen.toString();
}

function todayISO() {
    const date = new Date();
    return [date.getFullYear(), String(date.getMonth() + 1).padStart(2, '0'), String(date.getDate()).padStart(2, '0')].join('-');
}

function unknownPlus(text) {
    return String(text).split(/\r?\n/).some(line => /\+\+|plus\s+plus/i.test(line) && !/[0-9]+(?:\.[0-9]+)?\s*%/.test(line));
}

function normalizeProfile(input, sourceText) {
    const profile = {...input};
    const note = String(profile.note || '').trim();
    profile.note = note;
    const unknown = unknownPlus(note) || (unknownPlus(sourceText) && !/[0-9]+(?:\.[0-9]+)?\s*%/.test(note));
    const warnings = [];
    if (unknown) {
        profile.serviceChargeMode = profile.taxMode = 'UNKNOWN';
        profile.serviceChargePct = profile.taxPct = '';
        warnings.push('++ / plus plus has no evidenced percentages. Both charges stay UNKNOWN; no rates are assumed.');
    }
    for (const [modeField, pctField] of [['serviceChargeMode', 'serviceChargePct'], ['taxMode', 'taxPct']]) {
        const mode = profile[modeField];
        const pct = String(profile[pctField] || '').trim();
        profile[pctField] = pct;
        if (mode === 'EXCLUDED') {
            if (!/^[0-9]+$/.test(pct) || BigInt(pct) < 1n || BigInt(pct) > 2147483647n) {
                throw new Error(modeField + ': EXCLUDED requires a positive integer percentage.');
            }
        } else if (!['UNKNOWN', 'INCLUDED', 'ABSENT_VERIFIED'].includes(mode) || pct) {
            throw new Error(modeField + ': only EXCLUDED can have a percentage; clear the percentage for other modes.');
        }
        if (mode === 'ABSENT_VERIFIED' && !note) throw new Error(modeField + ': ABSENT_VERIFIED needs evidence text.');
    }
    if (!['UNKNOWN', 'COMPLETE_MENU', 'PARTIAL_MENU', 'RANGE_ONLY'].includes(profile.priceCompleteness)) {
        throw new Error('Select a valid priceCompleteness.');
    }
    return {profile, warnings};
}

function reviewedRow(original, edits, reviewer, date) {
    const row = {...original};
    for (const field of ['dishName', 'variantLabel', 'mealType', 'portionClass', 'portionEvidence', 'servesPeople']) {
        if (Object.hasOwn(edits, field)) row[field] = String(edits[field]).trim();
    }
    row.priceSen = rmToSen(edits.priceRM);
    row.verifiedBy = reviewer;
    row.verifiedDate = date;
    for (const field of ['itemId', 'dishId', 'dishName', 'restaurantId', 'sourceRef', 'sourceType', 'checkedAt', 'checkedBy']) {
        if (!row[field]) throw new Error(field + ' must not be blank.');
    }
    const choices = {
        mealType: ['MAIN', 'LIGHT', 'SNACK', 'DESSERT', 'DRINK', 'SIDE'],
        portionClass: ['STANDARD_SINGLE', 'SNACK_SIZE', 'CHILD_SIZE', 'SHARING', 'UNKNOWN'],
        portionEvidence: ['LABELLED_ON_MENU', 'STAFF_CONFIRMED', 'SEEN_IN_PHOTO', 'CONVENTIONAL_SINGLE_SERVE', 'NONE']
    };
    for (const [field, values] of Object.entries(choices)) {
        if (!values.includes(row[field])) throw new Error('Select a valid ' + field + '.');
    }
    if (row.portionClass === 'UNKNOWN' && row.portionEvidence !== 'NONE') throw new Error('UNKNOWN portions must use NONE evidence.');
    if (row.portionClass !== 'UNKNOWN' && row.portionEvidence === 'NONE') throw new Error('A serving claim needs evidence; otherwise use UNKNOWN / NONE.');
    if (row.servesPeople && (!['LABELLED_ON_MENU', 'STAFF_CONFIRMED'].includes(row.portionEvidence) || !(row.variantLabel || row.scopeNote))) {
        throw new Error('servesPeople needs labelled/staff evidence and exact wording in variantLabel or scopeNote.');
    }
    return row;
}

function csvText(fields, rows) {
    const quote = value => '"' + String(value == null ? '' : value).replace(/"/g, '""') + '"';
    return '\ufeff' + [fields.map(quote).join(','), ...rows.map(row => fields.map(field => quote(row[field])).join(','))].join('\r\n') + '\r\n';
}

function logEntry(ref, decision, oldRow, newRow) {
    const fields = Object.keys(newRow).filter(field => String(oldRow[field] || '') !== String(newRow[field] || ''));
    return {row: ref, decision, editedFields: JSON.stringify(fields),
        oldValues: JSON.stringify(Object.fromEntries(fields.map(field => [field, oldRow[field] || '']))),
        newValues: JSON.stringify(Object.fromEntries(fields.map(field => [field, newRow[field] || ''])))};
}

function buildExports(data, states, reviewerInput, profileInput, date = todayISO()) {
    const reviewer = String(reviewerInput).trim();
    if (!reviewer) throw new Error('Type the reviewer name before exporting.');
    if (states.length !== data.rows.length) throw new Error('Review state does not match the candidate.');
    const approved = [], log = [], seen = new Set();
    for (let index = 0; index < data.rows.length; index++) {
        const original = {...data.rows[index]}, state = states[index];
        if (state.approved && state.rejected) throw new Error(original.itemId + ': choose Approved or Reject, not both.');
        const decision = state.rejected ? 'REJECTED' : state.approved ? 'APPROVED' : 'UNCHECKED';
        let changed = {...original, ...state.edits};
        delete changed.priceRM;
        if (state.approved && !state.rejected) {
            try { changed = reviewedRow(original, state.edits, reviewer, date); }
            catch (error) { throw new Error(original.itemId + ': ' + error.message); }
            const key = JSON.stringify([changed.restaurantId, changed.dishId, changed.variantLabel]);
            if (seen.has(key)) throw new Error(original.itemId + ': duplicate dish and variant.');
            seen.add(key);
            approved.push(changed);
        } else {
            // Preserve even invalid discarded price edits in the log without approving them.
            const originalSen = String(original.priceSen);
            const oldRM = /^[0-9]+$/.test(originalSen) ? (BigInt(originalSen) / 100n).toString() + '.' + (BigInt(originalSen) % 100n).toString().padStart(2, '0') : originalSen;
            if (state.edits.priceRM !== oldRM) {
                changed.priceRM = state.edits.priceRM;
                original.priceRM = oldRM;
            }
        }
        log.push(logEntry(original.itemId, decision, original, changed));
    }
    if (!approved.length) throw new Error('Approve at least one menu row before exporting.');
    const normalized = normalizeProfile(profileInput, data.sourceText);
    const profile = {...normalized.profile, restaurantId: data.restaurantId,
        sourceRef: String(profileInput.sourceRef || '').trim(),
        checkedAt: date, checkedBy: reviewer};
    if (!profile.sourceRef) throw new Error('Outlet profile needs an evidence sourceRef.');
    const blankProfile = {restaurantId: data.restaurantId, serviceChargeMode: 'UNKNOWN', serviceChargePct: '',
        taxMode: 'UNKNOWN', taxPct: '', priceCompleteness: 'UNKNOWN', note: '', sourceRef: data.sourceRef, checkedAt: '', checkedBy: ''};
    log.push(logEntry('OUTLET_PROFILE', 'REVIEWED', blankProfile, profile));
    return {approved, profile, log, warnings: normalized.warnings, files: [
        {name: data.restaurantId + '_approved.csv', content: csvText(data.fields, approved)},
        {name: data.restaurantId + '_outlet_profile_approved.csv', content: csvText(data.profileFields, [profile])},
        {name: data.restaurantId + '_review_log.csv', content: csvText(['row', 'decision', 'editedFields', 'oldValues', 'newValues'], log)}
    ]};
}

function startReview() {
    const data = JSON.parse(document.getElementById('review-data').textContent);
    const reviewer = document.getElementById('reviewer');
    const exportButton = document.getElementById('export');
    const status = document.getElementById('status');
    const cards = [...document.querySelectorAll('.menu-row')];
    for (const image of document.querySelectorAll('img[data-photo]')) {
        if (Object.hasOwn(data.images, image.dataset.photo)) image.src = data.images[image.dataset.photo];
    }
    const getProfile = () => Object.fromEntries(['serviceChargeMode', 'serviceChargePct', 'taxMode', 'taxPct', 'priceCompleteness', 'sourceRef'].map(
        field => [field, document.getElementById('profile-' + field).value]).concat([['note', document.getElementById('profile-note').value]]));
    const enforcePlus = () => {
        const profile = getProfile();
        const plusOnly = unknownPlus(profile.note) || (unknownPlus(data.sourceText) && !/[0-9]+(?:\.[0-9]+)?\s*%/.test(profile.note));
        if (plusOnly) {
            for (const field of ['serviceChargeMode', 'taxMode']) document.getElementById('profile-' + field).value = 'UNKNOWN';
            for (const field of ['serviceChargePct', 'taxPct']) document.getElementById('profile-' + field).value = '';
        }
        document.getElementById('profile-warning').textContent = plusOnly ? '++ / plus plus without evidenced percentages: both charges stay UNKNOWN. Quote explicit charge percentages in the evidence text only if the source states them.' : '';
    };
    reviewer.addEventListener('input', () => { exportButton.disabled = !reviewer.value.trim(); });
    for (const card of cards) {
        const approved = card.querySelector('[data-decision=approved]');
        const rejected = card.querySelector('[data-decision=rejected]');
        approved.addEventListener('change', () => { if (approved.checked) rejected.checked = false; });
        rejected.addEventListener('change', () => { if (rejected.checked) approved.checked = false; });
    }
    for (const control of document.querySelectorAll('[id^=profile-]')) control.addEventListener('change', enforcePlus);
    document.getElementById('profile-note').addEventListener('input', enforcePlus);
    enforcePlus();
    let downloadUrls = [];
    exportButton.addEventListener('click', () => {
        status.textContent = '';
        const states = new Array(data.rows.length);
        for (const card of cards) {
            const state = {approved: card.querySelector('[data-decision=approved]').checked,
                rejected: card.querySelector('[data-decision=rejected]').checked,
                edits: Object.fromEntries([...card.querySelectorAll('[data-field]')].map(input => [input.dataset.field, input.value]))};
            states[Number(card.dataset.index)] = state;
            const rowError = card.querySelector('[data-error]');
            rowError.textContent = '';
            if (state.approved) {
                try { reviewedRow(data.rows[Number(card.dataset.index)], state.edits, reviewer.value.trim(), todayISO()); }
                catch (error) { rowError.textContent = error.message; }
            }
        }
        try {
            const result = buildExports(data, states, reviewer.value, getProfile());
            for (const url of downloadUrls) URL.revokeObjectURL(url);
            downloadUrls = [];
            document.getElementById('downloads').replaceChildren();
            for (const file of result.files) {
                const url = URL.createObjectURL(new Blob([file.content], {type: 'text/csv;charset=utf-8'}));
                downloadUrls.push(url);
                const download = () => {
                    const anchor = document.createElement('a');
                    anchor.href = url;
                    anchor.download = file.name;
                    document.body.append(anchor);
                    anchor.click();
                    anchor.remove();
                };
                const button = document.createElement('button');
                button.type = 'button';
                button.textContent = 'Download ' + file.name;
                button.addEventListener('click', download);
                document.getElementById('downloads').append(button);
                download();
            }
            status.textContent = 'Exported ' + result.approved.length + ' approved rows. Save all three CSVs in the restaurant folder, then run record_approval.py. ' + result.warnings.join(' ');
        } catch (error) { status.textContent = error.message; }
    });
}

if (typeof module !== 'undefined') module.exports = {rmToSen, unknownPlus, normalizeProfile, reviewedRow, csvText, buildExports, todayISO};
if (typeof document !== 'undefined') startReview();
