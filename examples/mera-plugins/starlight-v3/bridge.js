/* Minimal bridge for offline activities. No browser storage or network fallback. */
window.connectMera = function connectMera(onLifecycle = () => {}) {
  const native = window.MeraNative;
  if (!native) throw new Error('HOST_REQUIRED');
  let nextId = 0;
  const pending = new Map();
  native.onmessage = ({data}) => {
    let message;
    try { message = JSON.parse(data); } catch { return; }
    if (message?.v !== 1) return;
    if (message.event === 'pause' || message.event === 'resume') {
      onLifecycle(message.event);
      return;
    }
    const waiter = pending.get(message.id);
    if (!waiter) return;
    pending.delete(message.id);
    clearTimeout(waiter.timeout);
    if (message.ok === true) waiter.resolve(message.result);
    else waiter.reject(new Error(message.error?.code ?? 'BRIDGE_ERROR'));
  };
  return (method, params = {}) => new Promise((resolve, reject) => {
    const id = String(++nextId);
    const timeout = setTimeout(() => {
      pending.delete(id);
      reject(new Error('BRIDGE_TIMEOUT'));
    }, 5000);
    pending.set(id, {resolve, reject, timeout});
    try { native.postMessage(JSON.stringify({v: 1, id, method, params})); }
    catch (error) {
      clearTimeout(timeout);
      pending.delete(id);
      reject(error);
    }
  });
};

window.meraLocale = /^zh(?:-|$)/i.test(navigator.language) ? 'zh' : 'en';
document.documentElement.lang = window.meraLocale === 'zh' ? 'zh-CN' : 'en';
window.readRounds = function readRounds(raw) {
  if (raw === null) return 0;
  const {rounds} = JSON.parse(raw);
  if (!Number.isSafeInteger(rounds) || rounds < 0 || rounds >= Number.MAX_SAFE_INTEGER) {
    throw new Error('INVALID_SAVE');
  }
  return rounds;
};

window.finishMeraRound = async function finishMeraRound(call, counter, setStatus, rounds, summary) {
  setStatus('saving');
  try {
    await call('storage.set', {value: JSON.stringify({rounds: rounds + 1})});
  } catch (error) {
    setStatus('error', 'saveError', error);
    return;
  }
  counter.textContent = String(rounds + 1);
  try {
    try {
      await call('interaction.report', {outcome: 'completed', ...summary});
    } catch (error) {
      // The previous host rejects extra parameters before accepting the report.
      if (error.message !== 'INVALID_PARAMS') throw error;
      await call('interaction.report', {outcome: 'completed'});
    }
    setStatus('complete');
  } catch (error) {
    setStatus('error', 'reportError', error);
  }
};
