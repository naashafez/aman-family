// Browser end-to-end test of the parent web dashboard against a running API (AMAN_BASE).
// Simulates the child phone through the device API. Run: node server/tests/web/e2e.js
const { chromium } = require('playwright');
const B = process.env.AMAN_BASE || 'http://127.0.0.1:8000';
const out = process.env.AMAN_SHOTS || __dirname;
const ADMIN = process.env.AMAN_ADMIN_TOKEN || '';
const EMAIL = 'sara+' + Date.now() + '@example.com';
async function api(m, p, body, tok) {
  const r = await fetch(B + p, { method: m, headers: { 'Content-Type': 'application/json', ...(tok ? { Authorization: 'Bearer ' + tok } : {}) }, body: body ? JSON.stringify(body) : undefined });
  return r.status === 204 ? null : r.json();
}
(async () => {
  const browser = await chromium.launch({ args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream'] });
  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } });
  const errors = [];
  // the declined test card answers 402 on purpose; every other console error fails the test
  page.on('console', m => { if (m.type() === 'error' && !m.text().includes('status of 402')) errors.push(m.text()); });
  page.on('pageerror', e => errors.push(String(e)));
  // map tiles come from openstreetmap.org: serve a blank tile so the test needs no internet
  const tile = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=', 'base64');
  await page.route('https://tile.openstreetmap.org/**', r => r.fulfill({ contentType: 'image/png', body: tile }));
  const step = s => console.log('== ' + s);
  await page.goto(B + '/');
  await page.evaluate(() => localStorage.setItem('aman.lang', 'en'));
  await page.goto(B + '/app/#/register');
  step('register');
  await page.fill('input[name=name]', 'Sara');
  await page.fill('input[name=family]', 'The Testers');
  await page.fill('input[name=email]', EMAIL);
  await page.fill('input[name=password]', 'longpassword1');
  await page.click('button[type=submit]');
  await page.waitForSelector('text=The Testers');
  step('add child');
  await page.click('[data-test=add-child]');
  await page.fill('dialog input[name=name]', 'Omar');
  await page.fill('dialog input[name=birth_year]', '2015');
  await page.click('dialog button.pri');
  await page.waitForSelector('[data-test=pair-code]');
  await page.click('[data-test=pair-code]');
  const code = await page.getAttribute('[data-code]', 'data-code');
  console.log('code', code);
  step('simulate the child phone via the device API');
  const dev = await api('POST', '/v1/device/pair', { code, name: 'Omar phone', model: 'Pixel 8', os_version: '15', timezone: 'Europe/Istanbul' });
  const dt = dev.token;
  await api('PUT', '/v1/device/apps', { apps: [
    { package: 'com.roblox.client', label: 'Roblox', category: 'game' },
    { package: 'com.google.android.youtube', label: 'YouTube', category: 'video' },
    { package: 'org.khanacademy.android', label: 'Khan Academy', category: 'productivity' }] }, dt);
  const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Europe/Istanbul' });
  await api('PUT', '/v1/device/usage', { day: today, total_minutes: 95, blocked_attempts: 3, apps: [
    { package: 'com.roblox.client', label: 'Roblox', minutes: 60, category: 'game' },
    { package: 'com.google.android.youtube', label: 'YouTube', minutes: 35, category: 'video' }] }, dt);
  await api('PUT', '/v1/device/health', { accessibility: true, usage_access: true, vpn: true, device_admin: false, battery: 77, timezone: 'Europe/Istanbul' }, dt);
  await api('POST', '/v1/device/requests', { kind: 'extra_time', minutes: 20, reason: 'Finish homework video' }, dt);
  step('home shows usage');
  await page.goto(B + '/app/#/');
  await page.waitForSelector('[data-child]');
  const card = await page.textContent('[data-child]');
  if (!card.includes('1 h 35 min')) throw new Error('usage not shown: ' + card);
  if (!card.includes('1 pending')) throw new Error('pending not shown');
  await page.screenshot({ path: out + '/01-home-en.png' });
  const cid = await page.getAttribute('[data-child]', 'data-child');
  step('usage tab');
  await page.goto(B + `/app/#/child/${cid}/usage`);
  await page.waitForSelector('text=Roblox');
  await page.screenshot({ path: out + '/02-usage.png' });
  step('time tab: change limit, add exam schedule');
  await page.goto(B + `/app/#/child/${cid}/time`);
  await page.waitForSelector('[data-test=save-time]');
  const lim = page.locator('label.f input').first();
  await lim.fill('120');
  await page.selectOption('select >> nth=1', 'exam');
  await page.click('text=+ Add schedule');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT' && r.ok()),
    page.click('[data-test=save-time]'),
  ]);
  let pol = (await api('GET', `/v1/children/${cid}/policy`, null, await page.evaluate(() => localStorage.getItem('aman.token')))).policy;
  if (pol.daily_limit_minutes !== 120) throw new Error('limit not saved');
  if (!pol.schedules.some(s => s.kind === 'exam')) throw new Error('exam schedule not saved');
  await page.screenshot({ path: out + '/03-time.png', fullPage: true });
  step('time tab: a different limit for each day');
  await page.check('[data-day-limits]');
  await page.fill('[data-day="1"] input', '30');
  await page.fill('[data-day="7"] input', '');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT' && r.ok()),
    page.click('[data-test=save-time]'),
  ]);
  pol = (await api('GET', `/v1/children/${cid}/policy`, null, await page.evaluate(() => localStorage.getItem('aman.token')))).policy;
  if (!pol.day_limits || pol.day_limits[0] !== 30 || pol.day_limits[6] !== null || pol.day_limits[2] !== 120) throw new Error('day limits not saved ' + JSON.stringify(pol.day_limits));
  await page.screenshot({ path: out + '/03b-day-limits.png', fullPage: true });
  await page.uncheck('[data-day-limits]');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT' && r.ok()),
    page.click('[data-test=save-time]'),
  ]);
  step('apps tab: block Roblox, limit YouTube');
  await page.goto(B + `/app/#/child/${cid}/apps`);
  await page.waitForSelector('[data-pkg="com.roblox.client"]');
  await page.selectOption('[data-pkg="com.roblox.client"] select', 'block');
  await page.selectOption('[data-pkg="com.google.android.youtube"] select', 'limit');
  await page.fill('[data-pkg="com.google.android.youtube"] input', '45');
  await page.dispatchEvent('[data-pkg="com.google.android.youtube"] input', 'change');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT'),
    page.click('main button.pri >> text=Save'),
  ]);
  const tok = await page.evaluate(() => localStorage.getItem('aman.token'));
  pol = (await api('GET', `/v1/children/${cid}/policy`, null, tok)).policy;
  const rr = Object.fromEntries(pol.app_rules.map(r => [r.package, r]));
  if (rr['com.roblox.client']?.mode !== 'block' || rr['com.google.android.youtube']?.limit_minutes !== 45) throw new Error('app rules not saved ' + JSON.stringify(pol.app_rules));
  await page.screenshot({ path: out + '/04-apps.png' });
  step('web tab: domains');
  await page.goto(B + `/app/#/child/${cid}/web`);
  await page.waitForSelector('textarea');
  await page.locator('textarea').first().fill('https://www.TikTok.com/foryou\nbadsite.example');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT'),
    page.click('main button.pri >> text=Save'),
  ]);
  pol = (await api('GET', `/v1/children/${cid}/policy`, null, tok)).policy;
  if (!pol.web.blocked_domains.includes('tiktok.com')) throw new Error('domains not normalised');
  step('tasks');
  await page.goto(B + `/app/#/child/${cid}/tasks`);
  await page.click('text=+ New task');
  await page.fill('dialog input[name=title]', 'Clean your room');
  await page.click('dialog button.pri');
  await page.waitForSelector('text=Clean your room');
  step('rewards: give points, set the price, child swaps them');
  await page.click('[data-give-points]');
  await page.fill('dialog input[name=delta]', '50');
  await page.click('dialog button.pri');
  await page.waitForSelector('text=50 points');
  await page.fill('[data-rewards-cost]', '10');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT'),
    page.click('[data-rewards-save]'),
  ]);
  const red = await api('POST', '/v1/device/redeem', { minutes: 30 }, dt);
  if (red.cost !== 20 || red.points !== 30) throw new Error('redeem: ' + JSON.stringify(red));
  step('calls from strangers: add a trusted contact and block unknown callers');
  await page.goto(B + `/app/#/child/${cid}/apps`);
  await page.waitForSelector('[data-contacts]');
  await page.check('[data-block-unknown]');
  await page.click('[data-add-trusted]');
  await page.fill('dialog input[name=name]', 'Grandma');
  await page.fill('dialog input[name=number]', '+90 555 123 45 67');
  await page.click('dialog button.pri');
  await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/policy') && r.request().method() === 'PUT'),
    page.click('[data-contacts-save]'),
  ]);
  const cpol = (await api('GET', `/v1/children/${cid}/policy`, null, tok)).policy.contacts;
  if (!cpol.block_unknown_calls || cpol.trusted[0].name !== 'Grandma') throw new Error('contacts not saved: ' + JSON.stringify(cpol));
  step('weekly report');
  await page.goto(B + '/app/#/report');
  await page.waitForSelector('[data-report]');
  await page.screenshot({ path: out + '/04b-report.png' });
  await page.click('[data-report-span=month]');
  await page.waitForSelector('.chart.month');
  if ((await page.locator('.chart.month').first().locator('.c').count()) !== 30) throw new Error('month chart is not 30 days');
  await page.screenshot({ path: out + '/04c-report-month.png' });
  step('device tab shows health');
  await page.goto(B + `/app/#/child/${cid}/devices`);
  await page.waitForSelector('text=Omar phone');
  if (!(await page.textContent('main')).includes('✗ Uninstall protection')) throw new Error('health missing');
  await page.screenshot({ path: out + '/05-devices.png' });
  step('approve request');
  await page.goto(B + '/app/#/requests');
  await page.waitForSelector('[data-request]');
  await page.click('[data-request] button.pri');
  await page.waitForSelector('text=No pending requests');
  const st = await api('GET', '/v1/device/state', null, dt);
  console.log('device state grants', JSON.stringify(st.grants || st.today || Object.keys(st)));
  step('full lock and unlock code on request');
  await page.goto(B + '/app/#/');
  await page.waitForSelector('[data-child]');
  await page.click('[data-child] >> text=Lock now');
  await page.selectOption('dialog select[name=mode]', 'full');
  await page.click('dialog button.pri');
  await page.waitForResponse(r => r.url().includes('/lock') && r.request().method() === 'POST');
  const lockPol = (await api('GET', '/v1/device/state', null, dt)).policy;
  if (!lockPol.lock_full || !lockPol.lock_until) throw new Error('full lock not applied ' + JSON.stringify(lockPol));
  await api('POST', '/v1/device/requests', { kind: 'unlock_code' }, dt);
  await page.goto(B + '/app/#/requests');
  await page.waitForSelector('text=Asks for a code to unlock the phone');
  await page.click('[data-request] button.pri');
  await page.waitForSelector('[data-unlock-code]');
  const unlockCode = await page.getAttribute('[data-unlock-code]', 'data-unlock-code');
  await page.screenshot({ path: out + '/05b-unlock-code.png' });
  await page.click('dialog button.pri');
  const un = await api('POST', '/v1/device/unlock', { code: unlockCode }, dt);
  if (!un.policy || un.policy.lock_until !== null || un.policy.lock_full) throw new Error('unlock failed ' + JSON.stringify(un));
  step('a second device (a computer): lock only the computer, the phone stays open');
  const ptok = await page.evaluate(() => localStorage.getItem('aman.token'));
  const code2 = (await api('POST', `/v1/children/${cid}/pairing-code`, {}, ptok)).code;
  const pc = await api('POST', '/v1/device/pair', { code: code2, name: 'Omar PC', model: 'Windows', os_version: '11', timezone: 'Europe/Istanbul' });
  await page.goto(B + '/app/#/');
  await page.waitForSelector('[data-child]');
  await page.click(`[data-lock="${cid}"]`);
  const pcId = (await api('GET', `/v1/children/${cid}`, null, ptok)).devices.find(d => d.name === 'Omar PC').id;
  await page.selectOption('dialog select[name=device]', pcId);
  await page.selectOption('dialog select[name=minutes]', '30');
  await page.click('dialog button.pri');
  await page.waitForResponse(r => r.url().includes('/lock') && r.request().method() === 'POST');
  const pcPol = (await api('GET', '/v1/device/state', null, pc.token)).policy;
  const phonePol = (await api('GET', '/v1/device/state', null, dt)).policy;
  if (!pcPol.lock_until || phonePol.lock_until) throw new Error('per-device lock wrong ' + JSON.stringify([pcPol.lock_until, phonePol.lock_until]));
  await page.waitForSelector(`[data-lock="${cid}"]`);
  await page.click(`[data-lock="${cid}"]`);
  await page.selectOption('dialog select[name=minutes]', '0');
  await page.click('dialog button.pri');
  await page.waitForResponse(r => r.url().includes('/lock') && r.request().method() === 'POST');
  if ((await api('GET', '/v1/device/state', null, pc.token)).policy.lock_until) throw new Error('unlock all did not open the computer');
  await api('POST', '/v1/device/unlink', {}, pc.token);
  step('call the child from the browser; the phone (simulated) answers and hangs up');
  const phone = new WebSocket(B.replace('http', 'ws') + '/v1/calls/ws');
  const inbox = [];
  phone.onmessage = e => inbox.push(JSON.parse(e.data));
  await new Promise(r => { phone.onopen = r; });
  phone.send(JSON.stringify({ t: 'auth', token: dt }));
  const waitMsg = async (t, ms = 15000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) { const i = inbox.findIndex(m => m.t === t); if (i >= 0) return inbox.splice(i, 1)[0]; await new Promise(r => setTimeout(r, 100)); }
    throw new Error('no ' + t + ' message; got ' + JSON.stringify(inbox));
  };
  await waitMsg('ready');
  await page.goto(B + `/app/#/child/${cid}/overview`);
  await page.click('[data-call-start=voice]');
  const ring = await waitMsg('ring');
  if (ring.from.kind !== 'parent' || ring.video) throw new Error('bad ring ' + JSON.stringify(ring));
  await page.waitForSelector('[data-call-status=outgoing]');
  phone.send(JSON.stringify({ t: 'accept', call: ring.call }));
  await page.waitForSelector('[data-call-status=connecting]');
  const offer = await waitMsg('signal');
  if (offer.data.type !== 'offer' || !offer.data.sdp.includes('m=audio')) throw new Error('no audio offer from the browser');
  await page.screenshot({ path: out + '/05c-call.png' });
  phone.send(JSON.stringify({ t: 'hangup', call: ring.call }));
  await page.waitForSelector('[data-call-status=ended]');
  await page.waitForSelector('.call', { state: 'detached', timeout: 6000 });
  phone.close();
  step('encrypted chat: the browser and the (simulated) phone exchange messages and a photo');
  const { execFileSync } = require('child_process');
  const os = require('os'), path = require('path'), fs = require('fs');
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'aman-chat-'));
  const peer = (...args) => execFileSync('python3', [path.join(__dirname, '../../tools/chat_peer.py'), B, dt, path.join(tmp, 'child.pem'), ...args], { encoding: 'utf8' }).trim();
  const png = path.join(tmp, 'dot.png');
  fs.writeFileSync(png, Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=', 'base64'));
  await page.goto(B + `/app/#/child/${cid}/overview`);
  await page.click('[data-chat-start]');
  await page.waitForSelector('[data-chat-input]');
  const conv = 'child:' + cid;
  const sentByPhone = JSON.parse(peer('send', conv, 'Hi Mom, look 👋', png));
  if (sentByPhone.recipients !== 2) throw new Error('the browser key was not published: ' + JSON.stringify(sentByPhone));
  await page.waitForSelector('.bubble:not(.mine) >> text=Hi Mom, look 👋', { timeout: 15000 });
  await page.waitForSelector('.bubble:not(.mine) [data-att=image] img', { timeout: 15000 });
  await page.fill('[data-chat-input]', 'Dinner at 7 🍲');
  await page.keyboard.press('Enter');
  await page.waitForSelector('.bubble.mine >> text=Dinner at 7 🍲');
  const got = JSON.parse(peer('wait', conv, 'Dinner at 7', '20'));
  if (got.from !== 'Sara' || got.files.length) throw new Error('phone could not read the message ' + JSON.stringify(got));
  const note = path.join(tmp, 'homework.pdf');
  fs.writeFileSync(note, Buffer.alloc(300000, 7));
  await page.fill('[data-chat-input]', 'your homework');
  await page.setInputFiles('[data-chat-file]', note);
  await page.waitForSelector('.bubble.mine [data-att=file]', { timeout: 20000 });
  const withFile = JSON.parse(peer('wait', conv, 'your homework', '20'));
  if (withFile.files.length !== 1 || !withFile.files[0].ok || withFile.files[0].size !== 300000) throw new Error('attachment not readable ' + JSON.stringify(withFile));
  await page.waitForSelector('.bubble:not(.mine) [data-att=image] img');
  if (await page.locator('.bubble.mine >> text=Dinner at 7').count() !== 1) throw new Error('own message shown twice');
  await page.screenshot({ path: out + '/05d-chat.png' });
  await page.goto(B + '/app/#/chat');
  await page.waitForSelector('[data-conv=family]');
  step('live location: encrypted position on the map, route, a safe place the phone can read');
  const loc = JSON.parse(peer('location', cid, '41.0082,28.9784'));
  if (loc.recipients < 2) throw new Error('location not encrypted for the browser ' + JSON.stringify(loc));
  await page.click('[data-nav=location]');
  await page.waitForSelector(`[data-loc-point="${cid}"] >> text=±15`, { timeout: 15000 });
  await page.waitForSelector('.leaflet-tooltip >> text=Omar');
  await page.screenshot({ path: out + '/05e-location.png' });
  await page.click(`[data-loc-point="${cid}"] >> text=Route & places`);
  await page.waitForSelector('[data-loc-info] >> text=1 points');
  peer('location', cid, '41.0090,28.9790', 'sos');
  await page.waitForSelector('[data-loc-info] >> text=2 points', { timeout: 15000 });
  await page.click('[data-loc-map]', { position: { x: 200, y: 150 } });
  await page.fill('[data-zone-name]', 'Home');
  await page.click('[data-zone-save]');
  await page.waitForSelector('[data-zone=Home]');
  const zones = JSON.parse(peer('zones', cid, '-'));
  if (!zones || zones.zones[0].name !== 'Home' || !zones.zones[0].r) throw new Error('phone cannot read the safe place ' + JSON.stringify(zones));
  await page.selectOption('[data-loc-interval]', '5');
  await page.waitForTimeout(500);
  await page.reload();
  await page.waitForSelector('[data-loc-interval]');
  if (await page.inputValue('[data-loc-interval]') !== '5') throw new Error('location interval not saved');
  await page.screenshot({ path: out + '/05f-location-child.png' });
  step('notifications');
  await page.goto(B + '/app/#/notifications');
  await page.waitForSelector('text=Device Omar phone paired to Omar');
  await page.screenshot({ path: out + '/06-notifications.png' });
  step('settings: PIN');
  await page.goto(B + '/app/#/settings');
  await page.fill('input[type=password]', '4826');
  await page.click('main .card:nth-child(2) button.pri');
  await page.waitForSelector('text=PIN is set.', { timeout: 3000 }).catch(() => {});
  step('support ticket');
  await page.goto(B + '/app/#/support');
  await page.fill('form.card input', 'Roblox still opens');
  await page.fill('form.card textarea', 'After bedtime Roblox still opened once.');
  await page.click('[data-test=send-ticket]');
  await page.waitForSelector('[data-author=user]');
  const ticketUrl = page.url();
  step('billing: declined then paid (test mode)');
  await page.goto(B + '/app/#/billing');
  await page.waitForSelector('[data-plan=free]');
  await page.click('[data-buy=family_monthly]');
  await page.fill('dialog input[name=card]', '4000 0000 0000 0002');
  await page.click('[data-test=pay]');
  await page.waitForSelector('text=Declined');
  await page.click('[data-buy=family_yearly]');
  await page.fill('dialog input[name=card]', '4242 4242 4242 4242');
  await page.click('[data-test=pay]');
  await page.waitForSelector('[data-plan=family_yearly]');
  await page.screenshot({ path: out + '/10-billing.png', fullPage: true });
  if (ADMIN) {
    step('admin panel: stats, reply to the ticket');
    const admin = await browser.newPage({ viewport: { width: 1280, height: 900 } });
    admin.on('pageerror', e => errors.push(String(e)));
    await admin.goto(B + '/app/#/admin');
    await admin.evaluate(() => localStorage.setItem('aman.lang', 'en'));
    await admin.reload();
    await admin.fill('input[type=password]', 'wrong-token-wrong-token-wrong');
    await admin.click('button[type=submit]');
    await admin.waitForSelector('.err:not(:empty)');
    await admin.fill('input[type=password]', ADMIN);
    await admin.click('button[type=submit]');
    await admin.waitForSelector('[data-stat=open_tickets]');
    if (!(await admin.textContent('[data-stat=premium_families]')).match(/[1-9]/)) throw new Error('premium count');
    await admin.screenshot({ path: out + '/11-admin.png' });
    await admin.goto(B + '/app/#/admin/tickets');
    await admin.click('[data-ticket] a');
    await admin.fill('textarea', 'Thanks! Update the child app to 2.0.1.');
    await admin.click('[data-test=admin-reply]');
    await admin.waitForSelector('[data-ticket]');
    await admin.goto(B + '/app/#/admin/families');
    await admin.waitForSelector('td.ltr');
    await admin.close();
    await page.goto(ticketUrl);
    await page.reload();
    await page.waitForSelector('[data-author=staff]');
  }
  step('arabic + turkish');
  await page.selectOption('header select', 'ar');
  await page.goto(B + '/app/#/');
  await page.waitForSelector('[data-child]');
  if (await page.getAttribute('html', 'dir') !== 'rtl') throw new Error('not rtl');
  await page.screenshot({ path: out + '/07-home-ar.png' });
  await page.goto(B + `/app/#/child/${cid}/time`);
  await page.waitForSelector('[data-test=save-time]');
  await page.screenshot({ path: out + '/08-time-ar.png', fullPage: true });
  await page.selectOption('header select', 'tr');
  await page.waitForSelector('text=Süre ve programlar');
  step('mobile layout');
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(B + '/app/#/');
  await page.waitForSelector('[data-child]');
  await page.screenshot({ path: out + '/09-mobile-tr.png', fullPage: true });
  step('logout');
  await page.goto(B + '/app/#/settings');
  await page.click('text=Çıkış yap');
  await page.waitForSelector('input[name=email]');
  console.log('console errors:', errors.length ? errors : 'none');
  await browser.close();
  if (errors.length) process.exit(1);
  console.log('WEB OK');
})().catch(e => { console.error('FAIL', e); process.exit(1); });
