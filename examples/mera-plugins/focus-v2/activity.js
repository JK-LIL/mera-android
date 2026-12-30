{
  const byId = (id) => document.getElementById(id);
  const t = window.meraLocale === 'zh' ? {
    title: '与 Mera 一起专注', history: '完成次数', unit: '秒',
    start: '开始', cancel: '取消', finish: '完成', loading: '正在打开…',
    ready: '准备好开始。', running: '专注中…', paused: '计时已暂停。',
    finishable: '时间到。', saving: '正在保存…',
    complete: '已保存。返回活动列表后可查看 Mera 的回应。',
    hostError: '请在 Mera 中打开，并在插件管理中允许存档。',
    saveError: '未能保存这次专注。请返回并重新打开。',
    reportError: '进度已保存，Mera 未能收到结果。',
  } : {
    title: 'Mera Focus', history: 'Sessions completed', unit: 'Seconds',
    start: 'Start', cancel: 'Cancel', finish: 'Finish', loading: 'Opening…',
    ready: 'Ready to focus.', running: 'Focusing…', paused: 'Timer paused.',
    finishable: 'Time is up.', saving: 'Saving…',
    complete: 'Saved. Go back to Activities for Mera’s response.',
    hostError: 'Open this in Mera and allow saving in Plugin manager.',
    saveError: 'Could not save this session. Go back and reopen it.',
    reportError: 'Progress saved, but Mera could not receive the result.',
  };
  const duration = 15_000;
  const status = byId('status');
  const start = byId('start');
  const cancel = byId('cancel');
  const finish = byId('finish');
  const counter = byId('rounds');
  let call;
  let rounds = 0;
  let remaining = duration;
  let deadline = 0;
  let timer;
  let hostPaused = false;
  function setStatus(state, label = state, error) {
    status.dataset.state = state;
    status.textContent = error ? `${t[label]} (${error.message})` : t[label];
    start.disabled = state !== 'ready';
    cancel.disabled = !['running', 'paused', 'finishable'].includes(state);
    finish.disabled = state !== 'finishable';
  }
  function draw() {
    byId('seconds').textContent = String(Math.ceil(remaining / 1_000));
    byId('progress').value = (duration - remaining) / 1_000;
  }
  function tick() {
    remaining = Math.max(0, deadline - performance.now());
    draw();
    if (remaining > 0) timer = setTimeout(tick, 100);
    else setStatus('finishable');
  }
  function syncVisibility() {
    const state = status.dataset.state;
    if (hostPaused || document.hidden) {
      if (state !== 'running') return;
      clearTimeout(timer);
      remaining = Math.max(0, deadline - performance.now());
      draw();
      setStatus(remaining === 0 ? 'finishable' : 'paused');
    } else if (state === 'paused') {
      deadline = performance.now() + remaining;
      setStatus('running');
      tick();
    }
  }
  document.title = byId('title').textContent = t.title;
  byId('history').textContent = t.history;
  byId('unit').textContent = t.unit;
  start.textContent = t.start;
  cancel.textContent = t.cancel;
  finish.textContent = t.finish;
  setStatus('loading');
  start.addEventListener('click', () => {
    if (status.dataset.state !== 'ready') return;
    setStatus('paused');
    syncVisibility();
  });
  cancel.addEventListener('click', () => {
    if (cancel.disabled) return;
    clearTimeout(timer);
    remaining = duration;
    draw();
    setStatus('ready');
  });
  finish.addEventListener('click', () => {
    if (status.dataset.state !== 'finishable') return;
    const focusSeconds = Math.floor((duration - remaining) / 1000);
    window.finishMeraRound(call, counter, setStatus, rounds, {focusSeconds});
  });
  document.addEventListener('visibilitychange', syncVisibility);
  window.addEventListener('pagehide', () => clearTimeout(timer));
  (async () => {
    try {
      call = window.connectMera((event) => {
        hostPaused = event === 'pause';
        syncVisibility();
      });
      await call('ready');
      rounds = window.readRounds(await call('storage.get'));
      counter.textContent = String(rounds);
      setStatus('ready');
    } catch (error) {
      setStatus('error', 'hostError', error);
    }
  })();
}
