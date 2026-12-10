/* Android-to-Web adapter. No ROM file data crosses the WebView boundary.
 * The library DOM is what the original home-v5.js consumes on the website.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
(() => {
  'use strict';
  const host={
    hiddenCount:0,
    canScan:false,
    setLibrary(input){
      if (!input || !Array.isArray(input.games)) return;
      this.hiddenCount=Number(input.hiddenCount)||0;
      this.canScan=!!input.canScan;
      const list=document.getElementById('library-list');
      if (!list) return;
      const fragment=document.createDocumentFragment();
      for (const game of input.games) {
        if (typeof game.uri!=='string' || typeof game.fileName!=='string') continue;
        const li=document.createElement('li');
        li.dataset.gamePath=game.uri;
        li.dataset.gameFilename=game.fileName;
        li.dataset.gameTitle=String(game.name||game.fileName);
        li.dataset.cached='true';
        const filename=document.createElement('span');
        filename.textContent=game.fileName;
        li.append(filename);
        const play=document.createElement('button');play.type='button';play.textContent='Gioca';
        play.addEventListener('click',()=>window.GaemboyAndroid?.action('play',game.uri,''));
        li.append(play);
        if (typeof game.cover==='string' && /^https:\/\/appassets\.androidplatform\.net\/gaemboy3ds-native\//.test(game.cover)) {
          const img=new Image();img.src=game.cover;img.alt='';li.append(img);
        }
        fragment.append(li);
      }
      list.replaceChildren(fragment);
      window.Gaemboy3DSHome55?.nativeUpdate(input);
      window.dispatchEvent(new Event('gaemboy3ds:library-updated'));
    },
    notice(text,kind='info'){
      const el=document.querySelector('#gb3-status');
      if (!el) return;
      el.hidden=!text;el.dataset.kind=kind;el.textContent=String(text||'');
    },
    back(){
      const edit=document.querySelector('#gb3-edit-modal');
      if (edit && !edit.hidden) {edit.hidden=true;return true;}
      const cache=document.querySelector('#gb3-cache-modal');
      if (cache && !cache.hidden) {cache.hidden=true;return true;}
      const open=document.querySelector('#gb3-home .mini-card.open');
      if (open) {open.classList.remove('open');return true;}
      const openHero=document.querySelector('#gb3-home .gb55-open-actions');
      if (openHero) {openHero.classList.remove('gb55-open-actions');return true;}
      return false;
    }
  };
  document.addEventListener('click', event => {
    const link=event.target.closest('a[href]');
    if (!link || !/^https:\/\//.test(link.href)) return;
    event.preventDefault();
    window.GaemboyAndroid?.action('external','',link.href);
  },true);
  window.GaemboyAndroidHost=host;
  // Native Android accesses original content:// URIs directly, without any
  // browser OPFS cache. Expose status only to keep the Web Home renderer alive.
  window.Gaemboy3DSCacheLibrary=Object.freeze({
    enabled:true,
    status:()=>({supported:true,used:0,limit:0,copying:false,copyProgress:100}),
    fileForCover:async()=>null,
    chooseCacheGb:()=>false
  });
})();
