/* Pearl-white forepaw art for Mera's Android work avatar. */
(function () {
  'use strict';

  const typing = document.querySelector('html.embed-avatar #stage [data-avatar-prop="typing-paws"]');
  if (!typing) return;

  // These are the original keyboard contact points. The sip layer moves the same SVG nodes.
  const paws = [
    { side: 'left', placement: 'translate(357 751)' },
    { side: 'right', placement: 'translate(442 759) matrix(-1 0 -.105 1 0 0)' },
  ];
  const motions = paws.map(({ side }) =>
    typing.querySelector(`[data-typing-paw="${side}"] [data-typing-motion]`));
  if (motions.some(motion => !motion || motion.namespaceURI !== 'http://www.w3.org/2000/svg')) return;

  for (const [index, { side, placement }] of paws.entries()) {
    const motion = motions[index];
    if (motion.getAttribute('data-mera-forepaw') === side) continue;
    const id = `mera-forepaw-${side}`;
    // Keep the paint servers local to the motion group so they travel with it during a sip.
    motion.innerHTML = `
      <defs>
        <radialGradient id="${id}-fur" cx="39%" cy="54%" r="69%" gradientTransform="translate(0 -.08) scale(1 1.15)">
          <stop stop-color="#fffdfa"/>
          <stop offset=".51" stop-color="#faf4f9"/>
          <stop offset=".83" stop-color="#e4d8ef"/>
          <stop offset="1" stop-color="#c1aedb"/>
        </radialGradient>
        <linearGradient id="${id}-wrist" x2=".13" y2="1">
          <stop stop-color="#fffdfa" stop-opacity="0"/>
          <stop offset=".25" stop-color="#fffdfa" stop-opacity=".40"/>
          <stop offset=".55" stop-color="#fffdfa" stop-opacity=".92"/>
          <stop offset="1" stop-color="#f6edf7" stop-opacity="0"/>
        </linearGradient>
        <linearGradient id="${id}-edge" x2="0" y2="1">
          <stop stop-color="#aa94c3" stop-opacity="0"/>
          <stop offset=".35" stop-color="#ab96c3" stop-opacity=".18"/>
          <stop offset=".81" stop-color="#a18bbf" stop-opacity=".78"/>
          <stop offset="1" stop-color="#aa93c5"/>
        </linearGradient>
        <linearGradient id="${id}-fade" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="-96" y2="-61">
          <stop stop-color="#fff" stop-opacity="0"/>
          <stop offset=".43" stop-color="#fff" stop-opacity=".40"/>
          <stop offset="1" stop-color="#fff"/>
        </linearGradient>
        <mask id="${id}-blend" maskUnits="userSpaceOnUse" x="-50" y="-102" width="100" height="110" style="mask-type:alpha">
          <rect x="-50" y="-102" width="100" height="110" fill="url(#${id}-fade)"/>
        </mask>
        <radialGradient id="${id}-toe" cx="37%" cy="28%" r="75%">
          <stop stop-color="#fffefa"/>
          <stop offset=".59" stop-color="#faf1f8"/>
          <stop offset=".88" stop-color="#e6d6ee"/>
          <stop offset="1" stop-color="#cdb9e1"/>
        </radialGradient>
        <linearGradient id="${id}-root-shadow" x2="0" y2="1">
          <stop stop-color="#c1a7d5" stop-opacity=".06"/>
          <stop offset=".53" stop-color="#b89aca" stop-opacity=".46"/>
          <stop offset="1" stop-color="#d6c2e4" stop-opacity="0"/>
        </linearGradient>
        <linearGradient id="${id}-overfur" x2=".12" y2="1">
          <stop stop-color="#fbf5f9" stop-opacity="0"/>
          <stop offset=".57" stop-color="#fffaf9" stop-opacity=".91"/>
          <stop offset="1" stop-color="#e8d9ee" stop-opacity=".95"/>
        </linearGradient>
        <radialGradient id="${id}-blush" cx="48%" cy="17%" r="83%">
          <stop stop-color="#ffe2d7" stop-opacity=".87"/>
          <stop offset=".58" stop-color="#f9bace" stop-opacity=".80"/>
          <stop offset="1" stop-color="#e5a1c4" stop-opacity="0"/>
        </radialGradient>
      </defs>
      <g transform="${placement} scale(.925 1)" stroke-linecap="round" stroke-linejoin="round">
        <g mask="url(#${id}-blend)">
          <path d="M-32-88Q-21-98-5-95Q12-98 25-88Q28-78 21-66Q30-64 33-57L26-59Q34-51 35-42Q42-36 42-24C43-10 32-3 20-5C9 2-4 2-14-4C-25 1-38-7-40-18Q-42-27-38-34Q-39-42-35-49L-40-46Q-35-57-31-62L-36-58Q-30-71-32-88Z"
                fill="url(#${id}-fur)" stroke="url(#${id}-edge)" stroke-width="2"/>
          <path d="M-31-53Q-28-68-24-75Q-23-69-24-66Q-12-76-7-86Q-6-76-11-67Q3-72 9-82Q9-73 5-67Q14-68 19-74Q19-65 16-59Q27-56 29-48Q20-52 16-51Q20-44 18-38Q11-47 4-51Q8-43 3-37Q-4-44-7-52Q-11-42-18-41Q-16-47-15-52Q-23-45-28-44Q-27-51-24-55Z"
                fill="url(#${id}-wrist)"/>
          <path d="M-35-37Q-31-46-28-49M-25-43Q-19-51-18-57M-9-42Q-6-49-7-57M7-43Q7-48 4-53M26-40Q24-46 19-50"
                fill="none" stroke="#b29ac9" stroke-width="1.65" opacity=".46"/>
          <path d="M-29-41Q-23-49-22-56M-14-45Q-10-52-11-60M10-47Q9-53 5-57M22-45Q21-49 18-52"
                fill="none" stroke="#fffdfa" stroke-width="2.1" opacity=".85"/>
        </g>
        <path d="M-41-21C-41-31-34-38-25-38Q-17-39-12-33C-7-39 6-41 13-33C19-39 31-36 37-29C45-22 44-10 36-5Q28 1 18-3C9 4-5 4-14-2Q-26 2-35-5Q-42-10-41-21Z"
              fill="url(#${id}-toe)" stroke="#ad97c7" stroke-width="1.9"/>
        <path d="M-37-30Q-27-40-17-38Q-8-38 1-40Q16-41 27-37Q35-33 37-29Q31-26 25-28Q22-27 19-22Q14-26 8-26Q4-24 0-23Q-5-25-7-28Q-13-25-17-23Q-20-25-20-29Q-28-25-34-24Z"
              fill="url(#${id}-root-shadow)"/>
        <path d="M-31-47Q-20-54-10-54Q4-56 16-51Q24-49 30-41Q35-36 34-29Q27-32 24-36Q24-31 20-28Q14-32 11-38Q9-31 4-28Q-2-31-5-38Q-8-32-15-30L-15-37Q-22-32-28-32L-26-39Q-32-36-36-36Q-34-42-31-47Z"
              fill="url(#${id}-overfur)"/>
        <path d="M-27-37Q-23-38-20-43M-9-38Q-7-41-7-44M7-38Q6-41 5-42M22-36L19-40"
              fill="none" stroke="#fffdfa" stroke-width="1.7" opacity=".88"/>
        <path d="M-17-22Q-21-12-14-3M15-22Q22-13 18-4"
              fill="none" stroke="#ab90c2" stroke-width="2.15" opacity=".76"/>
        <path d="M-35-22Q-33-30-24-32M-11-22Q-8-32 1-33M20-25Q26-30 33-24"
              fill="none" stroke="#fffdfa" stroke-width="3.2" opacity=".89"/>
        <path d="M-33-10Q-32-16-25-16Q-19-15-20-9Q-24-4-31-7ZM-9-7Q-7-15 1-15Q10-15 11-8Q6-1-5-3ZM23-10Q24-16 31-17Q38-16 37-10Q34-5 27-6Z"
              fill="url(#${id}-blush)" opacity=".76"/>
        <path d="M-33-8Q-27-3-20-6M-9-3Q1 1 10-3M23-6Q30-4 35-9"
              fill="none" stroke="#fff6f4" stroke-width="1.35" opacity=".77"/>
      </g>`;
    motion.setAttribute('data-mera-forepaw', side);
  }
})();
