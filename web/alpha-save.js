import { sessionHeaders } from './api.js';

// The Android document picker supplies the destination. Each block is
// acknowledged before the next read, so a large file never fills JS memory.
export async function saveAndroidFile(bridge, file, current) {
  let resolve, reject, timer;
  function send(data, timeout = 30000) {
    if (!current()) throw new Error('Session ended');
    return new Promise((ok, fail) => {
      resolve = ok;
      reject = fail;
      timer = setTimeout(() => fail(new Error('File save timed out')), timeout);
      bridge.postMessage(data);
    });
  }
  bridge.onmessage = event => {
    clearTimeout(timer);
    if (event.data === 'ok') resolve();
    else reject(new Error('File save cancelled'));
  };
  let reader;
  try {
    await send(JSON.stringify({name: file.name, size: file.size ?? -1}), 120000);
    if (!current()) throw new Error('Session ended');
    const response = await fetch('/api/files/download?token=' + encodeURIComponent(file.token), {
      headers: sessionHeaders(), cache:'no-store', redirect:'error',
    });
    if (!response.ok || !response.body) throw new Error('Download failed');
    reader = response.body.getReader();
    while (current()) {
      const { value, done } = await reader.read();
      if (done) {
        await send('finish');
        return;
      }
      for (let i=0; i<value.length; i+=65536) {
        await send(value.slice(i, i+65536).buffer);
      }
    }
    throw new Error('Session ended');
  } catch (err) {
    try { await reader?.cancel(); } catch {}
    try { bridge.postMessage('cancel'); } catch {}
    throw err;
  } finally {
    clearTimeout(timer);
    bridge.onmessage = null;
  }
}
