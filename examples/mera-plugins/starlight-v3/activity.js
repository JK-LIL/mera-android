{
  const byId = (id) => document.getElementById(id);
  const t = window.meraLocale === 'zh' ? {
    title: '与 Mera 点亮星星', history: '完成轮数', star: '星星', finish: '完成',
    loading: '正在打开…', ready: '点亮三颗星，连成星座。', finishable: '星座已点亮。',
    saving: '正在保存…', complete: '已保存。返回活动列表后可查看 Mera 的回应。',
    normal: 'Mera 正望着夜空。', happy: 'Mera 今天很开心。',
    hostError: '请在 Mera 中打开，并在插件管理中允许存档。',
    saveError: '未能保存这轮。请返回并重新打开。', reportError: '进度已保存，Mera 未能收到结果。',
  } : {
    title: 'Mera Starlight', history: 'Rounds completed', star: 'Star', finish: 'Finish',
    loading: 'Opening…', ready: 'Light three stars to draw the constellation.',
    finishable: 'The constellation is lit.',
    saving: 'Saving…', complete: 'Saved. Go back to Activities for Mera’s response.',
    normal: 'Mera is watching the night sky.', happy: 'Mera is happy today.',
    hostError: 'Open this in Mera and allow saving in Plugin manager.',
    saveError: 'Could not save this round. Go back and reopen it.',
    reportError: 'Progress saved, but Mera could not receive the result.',
  };
  const status = byId('status');
  const finish = byId('finish');
  const counter = byId('rounds');
  const stars = [1, 2, 3].map((n) => byId(`star-${n}`));
  let call;
  let rounds = 0;
  const lit = new Set();
  function setStatus(state, label = state, error) {
    status.dataset.state = state;
    status.textContent = error ? `${t[label]} (${error.message})` : t[label];
    finish.disabled = state !== 'finishable';
  }
  document.title = byId('title').textContent = t.title;
  byId('history').textContent = t.history;
  finish.textContent = t.finish;
  setStatus('loading');
  stars.forEach((star, i) => {
    star.setAttribute('aria-label', `${t.star} ${i + 1}`);
    star.addEventListener('click', () => {
      if (status.dataset.state !== 'ready' || lit.has(i)) return;
      lit.add(i);
      star.setAttribute('aria-pressed', 'true');
      byId('line-1').dataset.lit = String(lit.has(0) && lit.has(1));
      byId('line-2').dataset.lit = String(lit.has(1) && lit.has(2));
      if (lit.size === stars.length) setStatus('finishable');
    });
  });
  finish.addEventListener('click', () => {
    if (status.dataset.state === 'finishable') window.finishMeraRound(call, counter, setStatus, rounds, {starsLit: lit.size});
  });
  (async () => {
    try {
      call = window.connectMera();
      await call('ready');
      rounds = window.readRounds(await call('storage.get'));
      counter.textContent = String(rounds);
    } catch (error) {
      setStatus('error', 'hostError', error);
      return;
    }
    try {
      const mood = await call('character.mood.read');
      if (mood === 'normal' || mood === 'happy') {
        byId('mood').textContent = t[mood];
        byId('mood').hidden = false;
      }
    } catch { /* Mood is optional; the stars remain available. */ }
    stars.forEach((star) => { star.disabled = false; });
    setStatus('ready');
  })();
}
