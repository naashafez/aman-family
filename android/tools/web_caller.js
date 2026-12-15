// Emulator test helper: the parent calls the child from the web dashboard in Chromium (fake mic/camera),
// so the phone's WebRTC stack has to complete a real connection with a browser.
// node web_caller.js <api-base> <parent-token> <child-id>    prints RINGING / ACCEPTED / ACTIVE / DONE
const { chromium } = require('playwright');
(async () => {
  const [base, token, cid] = process.argv.slice(2);
  const browser = await chromium.launch({ args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream',
    // expose real host addresses instead of mDNS names: the emulator cannot resolve .local names
    '--disable-features=WebRtcHideLocalIpsWithMdns'] });
  const page = await browser.newPage();
  page.on('console', m => { if (m.type() === 'error') console.log('console:', m.text()); });
  await page.goto(base + '/app/');
  await page.evaluate(t => localStorage.setItem('aman.token', t), token);
  await page.goto(base + `/app/#/child/${cid}/overview`);
  await page.reload();
  await page.click('[data-call-start=voice]');
  console.log('RINGING');
  // "connecting" can last only a moment, so either state proves the phone answered
  await page.waitForSelector('[data-call-status=connecting], [data-call-status=active]', { timeout: 90000 });
  console.log('ACCEPTED');
  await page.waitForSelector('[data-call-status=active]', { timeout: 45000 });
  console.log('ACTIVE');
  await page.waitForTimeout(6000);
  await page.click('[data-call=call_hang_up]');
  await page.waitForTimeout(1000);
  console.log('DONE');
  await browser.close();
})().catch(e => { console.log('FAIL', e.message); process.exit(1); });
