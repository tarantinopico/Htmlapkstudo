package com.example.data

import com.example.model.BridgeModule
import com.example.model.IconPreset
import com.example.model.ProjectBuildConfig

/**
 * Built-in sample HTML/CSS/JS projects using strictly the public AndroidBridge SDK 1.0.0.
 */
object SampleProjects {

    data class SampleSpec(
        val id: String,
        val name: String,
        val config: ProjectBuildConfig,
        val files: Map<String, String>
    )

    fun allSamples(): List<SampleSpec> = listOf(
        offlineCardSample(),
        fileManagerSample(),
        diagnosticsSample()
    )

    private fun offlineCardSample(): SampleSpec = SampleSpec(
        id = "sample_offline_web",
        name = "Offline poznámky & web",
        config = ProjectBuildConfig(
            appLabel = "Offline Poznámky",
            packageName = "com.htmlstudio.sample.notes",
            versionCode = 1,
            versionName = "1.0.0",
            bridgeEnabled = false,
            enabledModules = emptySet(),
            iconPreset = IconPreset.STUDIO_CODE,
            iconAccentHex = "#2563EB"
        ),
        files = mapOf(
            "index.html" to """
                <!doctype html>
                <html lang="cs">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>Offline Poznámky</title>
                  <link rel="stylesheet" href="styles.css">
                </head>
                <body>
                  <main class="wrap">
                    <header class="hero">
                      <span class="badge">100% OFFLINE</span>
                      <h1>Moje offline poznámky</h1>
                      <p>Ukázka čisté HTML/CSS/JS aplikace s localStorage bez oprávnění a bez Bridge.</p>
                    </header>
                    <section class="composer">
                      <input id="title" type="text" placeholder="Nadpis poznámky…" maxlength="80">
                      <textarea id="body" rows="3" placeholder="Text poznámky…"></textarea>
                      <button id="saveBtn">Uložit poznámku</button>
                    </section>
                    <ul id="list" class="notes"></ul>
                  </main>
                  <script src="app.js"></script>
                </body>
                </html>
            """.trimIndent(),
            "styles.css" to """
                :root {
                  color-scheme: light dark;
                  --bg: #f8fafc; --card: #ffffff; --text: #0f172a; --muted: #64748b; --accent: #2563eb; --border: #e2e8f0;
                }
                @media (prefers-color-scheme: dark) {
                  :root { --bg: #0b1120; --card: #111827; --text: #f1f5f9; --muted: #94a3b8; --accent: #60a5fa; --border: #1f2937; }
                }
                * { box-sizing: border-box; }
                body { margin: 0; font-family: system-ui, sans-serif; background: var(--bg); color: var(--text); }
                .wrap { max-width: 640px; margin: 0 auto; padding: 16px; display: grid; gap: 16px; }
                .badge { display: inline-block; padding: 4px 10px; border-radius: 999px; background: var(--accent); color: #fff; font-size: 12px; font-weight: 700; }
                .composer { background: var(--card); border: 1px solid var(--border); border-radius: 16px; padding: 14px; display: grid; gap: 10px; }
                input, textarea { width: 100%; padding: 12px; border-radius: 10px; border: 1px solid var(--border); background: transparent; color: inherit; font: inherit; }
                button { min-height: 48px; border: 0; border-radius: 12px; background: var(--accent); color: #fff; font-weight: 600; font: inherit; cursor: pointer; }
                .notes { list-style: none; padding: 0; margin: 0; display: grid; gap: 10px; }
                .note { background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 14px; }
                .note h3 { margin: 0 0 6px; font-size: 16px; }
                .note p { margin: 0 0 8px; color: var(--muted); white-space: pre-wrap; }
                .del { min-height: 36px; padding: 6px 12px; background: #ef4444; font-size: 13px; }
            """.trimIndent(),
            "app.js" to """
                const KEY = 'offline_notes_v1';
                const listEl = document.getElementById('list');
                const titleEl = document.getElementById('title');
                const bodyEl = document.getElementById('body');
                let notes = JSON.parse(localStorage.getItem(KEY) || '[]');
                function render() {
                  listEl.innerHTML = '';
                  if (!notes.length) {
                    const empty = document.createElement('li');
                    empty.className = 'note';
                    empty.textContent = 'Zatím žádné poznámky.';
                    listEl.appendChild(empty);
                    return;
                  }
                  notes.forEach((n, idx) => {
                    const li = document.createElement('li');
                    li.className = 'note';
                    const h = document.createElement('h3'); h.textContent = n.title;
                    const p = document.createElement('p'); p.textContent = n.body;
                    const b = document.createElement('button'); b.className = 'del'; b.textContent = 'Smazat';
                    b.onclick = () => { notes.splice(idx, 1); save(); };
                    li.append(h, p, b);
                    listEl.appendChild(li);
                  });
                }
                function save() { localStorage.setItem(KEY, JSON.stringify(notes)); render(); }
                document.getElementById('saveBtn').onclick = () => {
                  const t = titleEl.value.trim(); const b = bodyEl.value.trim();
                  if (!t && !b) return;
                  notes.unshift({ title: t || 'Bez názvu', body: b });
                  titleEl.value = ''; bodyEl.value = '';
                  save();
                };
                render();
            """.trimIndent()
        )
    )

    private fun fileManagerSample(): SampleSpec = SampleSpec(
        id = "sample_file_manager",
        name = "Správce souborů (SDK 1.0)",
        config = ProjectBuildConfig(
            appLabel = "Správce Souborů",
            packageName = "com.htmlstudio.sample.files",
            versionCode = 1,
            versionName = "1.0.0",
            bridgeEnabled = true,
            enabledModules = setOf(
                BridgeModule.FILES,
                BridgeModule.PERMISSIONS,
                BridgeModule.DEVICE,
                BridgeModule.DIALOG,
                BridgeModule.HAPTICS,
                BridgeModule.CLIPBOARD,
                BridgeModule.SHARE,
                BridgeModule.EVENTS,
                BridgeModule.APP
            ),
            allFilesAccess = true,
            safEnabled = true,
            iconPreset = IconPreset.FILE_MANAGER,
            iconAccentHex = "#0F766E"
        ),
        files = mapOf(
            "index.html" to """
                <!doctype html>
                <html lang="cs">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>Správce souborů</title>
                  <link rel="stylesheet" href="styles.css">
                </head>
                <body>
                  <header class="topbar">
                    <div class="title-row">
                      <h1>Správce souborů</h1>
                      <span id="permBadge" class="chip">Kontroluji…</span>
                    </div>
                    <div class="toolbar">
                      <button id="btnAllFiles" class="btn-sec">All files</button>
                      <button id="btnSafDir" class="btn-sec">+ SAF složka</button>
                      <button id="btnNewDir" class="btn-sec">+ Složka</button>
                      <button id="btnNewFile" class="btn-sec">+ Soubor</button>
                    </div>
                    <div class="search-row">
                      <input id="searchInput" type="search" placeholder="Hledat v aktuální složce…">
                      <button id="btnSearch" class="btn-pri">Hledat</button>
                      <select id="sortSelect" aria-label="Řazení">
                        <option value="name">Název</option>
                        <option value="size">Velikost</option>
                        <option value="modified">Datum</option>
                      </select>
                      <label class="toggle"><input id="chkHidden" type="checkbox"> Skryté</label>
                    </div>
                    <div id="rootsBar" class="roots"></div>
                    <div id="pathBar" class="path-bar"></div>
                  </header>

                  <section id="progressBox" class="progress-box hidden">
                    <div class="progress-row">
                      <span id="progressText">Pracuji…</span>
                      <button id="btnCancelOp" class="btn-danger">Stop</button>
                    </div>
                    <progress id="progressBar" max="100" value="0"></progress>
                  </section>

                  <section id="selectionBar" class="sel-bar hidden">
                    <span id="selCount">0 vybráno</span>
                    <button id="btnCopySel" class="btn-sec">Kopírovat sem</button>
                    <button id="btnMoveSel" class="btn-sec">Přesunout sem</button>
                    <button id="btnZipSel" class="btn-sec">ZIP</button>
                    <button id="btnClearSel" class="btn-sec">Zrušit</button>
                  </section>

                  <main id="fileList" class="file-list"></main>

                  <section id="editorModal" class="modal hidden">
                    <div class="modal-card">
                      <div class="modal-head">
                        <strong id="editorTitle">Soubor</strong>
                        <button id="btnCloseEditor" class="btn-sec">Zavřít</button>
                      </div>
                      <textarea id="editorArea" rows="14"></textarea>
                      <div class="modal-actions">
                        <button id="btnSaveFile" class="btn-pri">Uložit UTF-8</button>
                      </div>
                    </div>
                  </section>

                  <pre id="statusLine" class="status"></pre>
                  <script src="app.js"></script>
                </body>
                </html>
            """.trimIndent(),
            "styles.css" to """
                :root { color-scheme: light dark; --bg: #f1f5f9; --card: #ffffff; --text: #0f172a; --muted: #475569; --pri: #0f766e; --border: #cbd5e1; --danger: #dc2626; }
                @media (prefers-color-scheme: dark) {
                  :root { --bg: #0b1120; --card: #111827; --text: #f8fafc; --muted: #94a3b8; --pri: #14b8a6; --border: #1e293b; --danger: #ef4444; }
                }
                * { box-sizing: border-box; }
                body { margin: 0; font-family: system-ui, sans-serif; background: var(--bg); color: var(--text); padding-bottom: 64px; }
                .topbar { position: sticky; top: 0; z-index: 5; background: var(--card); border-bottom: 1px solid var(--border); padding: 12px; display: grid; gap: 8px; }
                .title-row { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
                h1 { margin: 0; font-size: 18px; }
                .chip { font-size: 12px; padding: 4px 10px; border-radius: 999px; background: var(--border); }
                .toolbar, .search-row, .roots, .sel-bar { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
                input, select, textarea { padding: 10px; border-radius: 10px; border: 1px solid var(--border); background: var(--bg); color: inherit; font: inherit; }
                #searchInput { flex: 1; min-width: 140px; }
                button { min-height: 44px; padding: 8px 12px; border-radius: 10px; border: 1px solid var(--border); font: inherit; font-weight: 600; cursor: pointer; }
                .btn-pri { background: var(--pri); color: #fff; border-color: transparent; }
                .btn-sec { background: transparent; color: inherit; }
                .btn-danger { background: var(--danger); color: #fff; border-color: transparent; }
                .path-bar { font-size: 12px; color: var(--muted); overflow-wrap: anywhere; }
                .file-list { padding: 10px; display: grid; gap: 8px; }
                .entry { background: var(--card); border: 1px solid var(--border); border-radius: 12px; padding: 10px; display: grid; gap: 6px; }
                .entry-main { display: flex; align-items: center; gap: 10px; }
                .entry-name { font-weight: 600; overflow-wrap: anywhere; flex: 1; }
                .entry-meta { font-size: 12px; color: var(--muted); }
                .entry-actions { display: flex; flex-wrap: wrap; gap: 6px; }
                .entry-actions button { min-height: 36px; padding: 4px 10px; font-size: 12px; }
                .progress-box, .sel-bar { margin: 10px; padding: 10px; background: var(--card); border: 1px solid var(--border); border-radius: 12px; }
                .progress-row { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
                progress { width: 100%; height: 10px; }
                .hidden { display: none !important; }
                .modal { position: fixed; inset: 0; background: rgba(0,0,0,0.6); display: flex; align-items: center; justify-content: center; padding: 16px; z-index: 20; }
                .modal-card { width: 100%; max-width: 600px; background: var(--card); border-radius: 16px; padding: 14px; display: grid; gap: 10px; }
                .modal-head, .modal-actions { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
                .status { margin: 10px; font-size: 12px; color: var(--muted); white-space: pre-wrap; overflow-wrap: anywhere; }
            """.trimIndent(),
            "app.js" to """
                let currentDir = null;
                let currentParent = null;
                let selectedClipboard = [];
                let activeOpId = null;
                let editingRef = null;
                let nextPageCursor = null;

                const statusEl = document.getElementById('statusLine');
                const listEl = document.getElementById('fileList');
                const rootsBar = document.getElementById('rootsBar');
                const pathBar = document.getElementById('pathBar');
                const permBadge = document.getElementById('permBadge');
                const progressBox = document.getElementById('progressBox');
                const progressBar = document.getElementById('progressBar');
                const progressText = document.getElementById('progressText');
                const selBar = document.getElementById('selectionBar');
                const selCount = document.getElementById('selCount');

                function setStatus(msg) { statusEl.textContent = msg; }
                function formatBytes(b) {
                  if (b === null || b === undefined) return '—';
                  if (b < 1024) return b + ' B';
                  if (b < 1048576) return (b / 1024).toFixed(1) + ' KiB';
                  return (b / 1048576).toFixed(2) + ' MiB';
                }

                async function init() {
                  if (!window.AndroidBridge) { setStatus('AndroidBridge není dostupný.'); return; }
                  await AndroidBridge.ready();
                  await AndroidBridge.app.setBackHandler(true);
                  AndroidBridge.events.on('back', async () => {
                    if (currentParent) await openDir(currentParent);
                    else await AndroidBridge.app.defaultBack();
                  });
                  AndroidBridge.events.on('operationProgress', (ev) => {
                    if (ev.operationId !== activeOpId) return;
                    progressBox.classList.remove('hidden');
                    progressText.textContent = ev.phase + ' (' + formatBytes(ev.bytesDone) + ')';
                    if (ev.bytesTotal) progressBar.value = Math.min(100, Math.round((ev.bytesDone * 100) / ev.bytesTotal));
                  });
                  AndroidBridge.events.on('permissionsChanged', refreshPermissions);
                  await refreshPermissions();
                  await refreshRoots(true);
                }

                async function refreshPermissions() {
                  const p = await AndroidBridge.permissions.check('MANAGE_EXTERNAL_STORAGE');
                  permBadge.textContent = 'All-Files: ' + p.state;
                }

                async function refreshRoots(openFirst) {
                  const roots = await AndroidBridge.files.getRoots();
                  rootsBar.innerHTML = '';
                  roots.forEach((r) => {
                    const b = document.createElement('button');
                    b.className = 'btn-sec';
                    b.textContent = r.name;
                    b.onclick = () => openDir(r.ref);
                    rootsBar.appendChild(b);
                  });
                  if (openFirst && roots.length) {
                    const pref = roots.find(r => r.kind === 'shared') || roots[0];
                    await openDir(pref.ref);
                  }
                }

                async function openDir(dirRef, appendPage = false) {
                  try {
                    const opts = {
                      limit: 100,
                      includeHidden: document.getElementById('chkHidden').checked,
                      sort: document.getElementById('sortSelect').value
                    };
                    if (appendPage && nextPageCursor) opts.cursor = nextPageCursor;
                    const page = await AndroidBridge.files.list(dirRef, opts);
                    currentDir = dirRef;
                    currentParent = await AndroidBridge.files.getParent(dirRef);
                    nextPageCursor = page.nextCursor;
                    pathBar.textContent = dirRef;
                    if (!appendPage) listEl.innerHTML = '';

                    if (!appendPage && currentParent) {
                      const up = document.createElement('button');
                      up.className = 'btn-sec';
                      up.textContent = '⬆ O úroveň výš';
                      up.onclick = () => openDir(currentParent);
                      listEl.appendChild(up);
                    }
                    renderEntries(page.items);
                    if (nextPageCursor) {
                      const more = document.createElement('button');
                      more.className = 'btn-pri';
                      more.textContent = 'Načíst další stránku';
                      more.onclick = () => { more.remove(); openDir(dirRef, true); };
                      listEl.appendChild(more);
                    }
                  } catch (e) { setStatus((e.code || 'ERR') + ': ' + e.message); }
                }

                function renderEntries(items) {
                  items.forEach((item) => {
                    const card = document.createElement('div');
                    card.className = 'entry';
                    const main = document.createElement('div');
                    main.className = 'entry-main';
                    const chk = document.createElement('input');
                    chk.type = 'checkbox';
                    chk.checked = selectedClipboard.includes(item.ref);
                    chk.onchange = () => {
                      if (chk.checked) selectedClipboard.push(item.ref);
                      else selectedClipboard = selectedClipboard.filter(x => x !== item.ref);
                      updateSelBar();
                    };
                    const nameBtn = document.createElement('div');
                    nameBtn.className = 'entry-name';
                    nameBtn.textContent = (item.kind === 'directory' ? '📁 ' : '📄 ') + item.name;
                    nameBtn.onclick = () => {
                      if (item.kind === 'directory') openDir(item.ref);
                      else openTextEditor(item);
                    };
                    main.append(chk, nameBtn);

                    const meta = document.createElement('div');
                    meta.className = 'entry-meta';
                    meta.textContent = `${'$'}{item.kind === 'directory' ? 'Složka' : formatBytes(item.size)} · ${'$'}{item.mimeType || ''}`;

                    const actions = document.createElement('div');
                    actions.className = 'entry-actions';
                    const btnRename = mkBtn('Přejmenovat', async () => {
                      const nn = await AndroidBridge.dialog.prompt({ title: 'Přejmenovat', message: 'Nový název:', defaultValue: item.name });
                      if (nn) { await AndroidBridge.files.rename(item.ref, nn, { conflict: 'error' }); await openDir(currentDir); }
                    });
                    const btnDel = mkBtn('Smazat', async () => {
                      await AndroidBridge.files.delete(item.ref, { recursive: item.kind === 'directory' });
                      await openDir(currentDir);
                    });
                    actions.append(btnRename, btnDel);

                    if (item.kind === 'file') {
                      actions.append(
                        mkBtn('Otevřít', () => AndroidBridge.files.open(item.ref)),
                        mkBtn('Sdílet', () => AndroidBridge.files.share([item.ref])),
                        mkBtn('Cesta', () => AndroidBridge.clipboard.writeText(item.ref))
                      );
                      if (item.name.toLowerCase().endsWith('.zip')) {
                        actions.append(mkBtn('Rozbalit', async () => {
                          await runOp('unzip', opId => AndroidBridge.files.unzip(item.ref, currentDir, { operationId: opId, conflict: 'rename' }));
                          await openDir(currentDir);
                        }));
                      }
                    }
                    card.append(main, meta, actions);
                    listEl.appendChild(card);
                  });
                }

                function mkBtn(label, fn) {
                  const b = document.createElement('button');
                  b.className = 'btn-sec';
                  b.textContent = label;
                  b.onclick = async () => { try { await fn(); } catch (e) { setStatus((e.code || 'ERR') + ': ' + e.message); } };
                  return b;
                }

                function updateSelBar() {
                  selCount.textContent = `${'$'}{selectedClipboard.length} vybráno`;
                  selBar.classList.toggle('hidden', selectedClipboard.length === 0);
                }

                async function openTextEditor(item) {
                  try {
                    const txt = await AndroidBridge.files.readText(item.ref, { maxBytes: 1048576 });
                    editingRef = item.ref;
                    document.getElementById('editorTitle').textContent = item.name;
                    document.getElementById('editorArea').value = txt;
                    document.getElementById('editorModal').classList.remove('hidden');
                  } catch (e) { setStatus((e.code || 'ERR') + ': ' + e.message); }
                }

                async function runOp(label, fn) {
                  activeOpId = crypto.randomUUID ? crypto.randomUUID() : ('op_' + Date.now());
                  progressBar.value = 0;
                  progressBox.classList.remove('hidden');
                  progressText.textContent = label + '…';
                  try { return await fn(activeOpId); }
                  finally { activeOpId = null; progressBox.classList.add('hidden'); }
                }

                document.getElementById('btnAllFiles').onclick = async () => {
                  await AndroidBridge.permissions.request('MANAGE_EXTERNAL_STORAGE');
                  await refreshPermissions();
                  await refreshRoots(true);
                };
                document.getElementById('btnSafDir').onclick = async () => {
                  try { const r = await AndroidBridge.files.pickDirectory({ persist: true }); await refreshRoots(false); await openDir(r.ref); }
                  catch (e) { setStatus(e.message); }
                };
                document.getElementById('btnNewDir').onclick = async () => {
                  const n = await AndroidBridge.dialog.prompt({ title: 'Nová složka', message: 'Název složky:' });
                  if (n && currentDir) { await AndroidBridge.files.mkdir(currentDir, n); await openDir(currentDir); }
                };
                document.getElementById('btnNewFile').onclick = async () => {
                  const n = await AndroidBridge.dialog.prompt({ title: 'Nový soubor', message: 'Název souboru:', defaultValue: 'poznamka.txt' });
                  if (n && currentDir) { await AndroidBridge.files.createFile(currentDir, n, 'text/plain'); await openDir(currentDir); }
                };
                document.getElementById('btnSearch').onclick = async () => {
                  const q = document.getElementById('searchInput').value.trim();
                  if (!q || !currentDir) return;
                  const res = await runOp('search', opId => AndroidBridge.files.search(currentDir, q, { recursive: true, operationId: opId }));
                  listEl.innerHTML = '';
                  renderEntries(res.items);
                  setStatus('Nalezeno: ' + res.items.length);
                };
                document.getElementById('btnCancelOp').onclick = () => { if (activeOpId) AndroidBridge.files.cancelOperation(activeOpId); };
                document.getElementById('btnCopySel').onclick = async () => {
                  for (const s of selectedClipboard) await runOp('copy', opId => AndroidBridge.files.copy(s, currentDir, { operationId: opId, conflict: 'rename' }));
                  selectedClipboard = []; updateSelBar(); await openDir(currentDir);
                };
                document.getElementById('btnMoveSel').onclick = async () => {
                  for (const s of selectedClipboard) await runOp('move', opId => AndroidBridge.files.move(s, currentDir, { operationId: opId, conflict: 'rename' }));
                  selectedClipboard = []; updateSelBar(); await openDir(currentDir);
                };
                document.getElementById('btnZipSel').onclick = async () => {
                  const name = await AndroidBridge.dialog.prompt({ title: 'Vytvořit ZIP', message: 'Název archivu:', defaultValue: 'archiv.zip' });
                  if (name && selectedClipboard.length) {
                    await runOp('zip', opId => AndroidBridge.files.zip(selectedClipboard, currentDir, name, { operationId: opId, conflict: 'rename' }));
                    selectedClipboard = []; updateSelBar(); await openDir(currentDir);
                  }
                };
                document.getElementById('btnClearSel').onclick = () => { selectedClipboard = []; updateSelBar(); openDir(currentDir); };
                document.getElementById('btnCloseEditor').onclick = () => document.getElementById('editorModal').classList.add('hidden');
                document.getElementById('btnSaveFile').onclick = async () => {
                  if (!editingRef) return;
                  await AndroidBridge.files.writeText(editingRef, document.getElementById('editorArea').value);
                  document.getElementById('editorModal').classList.add('hidden');
                  await openDir(currentDir);
                };
                document.getElementById('chkHidden').onchange = () => currentDir && openDir(currentDir);
                document.getElementById('sortSelect').onchange = () => currentDir && openDir(currentDir);

                init();
            """.trimIndent()
        )
    )

    private fun diagnosticsSample(): SampleSpec = SampleSpec(
        id = "sample_bridge_diag",
        name = "Diagnostika Bridge SDK",
        config = ProjectBuildConfig(
            appLabel = "Bridge Diagnostika",
            packageName = "com.htmlstudio.sample.diag",
            versionCode = 1,
            versionName = "1.0.0",
            bridgeEnabled = true,
            enabledModules = BridgeModule.entries.toSet(),
            internetEnabled = true,
            allowedHttpsHosts = listOf("example.com", "httpbin.org"),
            iconPreset = IconPreset.TERMINAL,
            iconAccentHex = "#4F46E5"
        ),
        files = mapOf(
            "index.html" to """
                <!doctype html>
                <html lang="cs">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>Diagnostika Bridge SDK</title>
                  <style>
                    :root { color-scheme: light dark; font-family: system-ui, sans-serif; }
                    body { margin: 0; padding: 16px; display: grid; gap: 10px; }
                    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 8px; }
                    button { min-height: 48px; border-radius: 10px; border: 1px solid #64748b44; font: inherit; font-weight: 600; cursor: pointer; }
                    pre { background: #64748b18; padding: 12px; border-radius: 12px; white-space: pre-wrap; overflow-wrap: anywhere; font-size: 12px; }
                  </style>
                </head>
                <body>
                  <h2>Diagnostika AndroidBridge 1.0</h2>
                  <div class="grid">
                    <button id="bCaps">Capabilities</button>
                    <button id="bInfo">Device Info</button>
                    <button id="bBat">Baterie & Síť</button>
                    <button id="bVib">Vibrace (success)</button>
                    <button id="bClip">Schránka</button>
                    <button id="bPref">Preferences</button>
                    <button id="bDlg">Dialog Prompt</button>
                    <button id="bHttp">HTTP GET example.com</button>
                  </div>
                  <pre id="out">Připraveno.</pre>
                  <script>
                    const out = document.getElementById('out');
                    const show = (v) => { out.textContent = typeof v === 'string' ? v : JSON.stringify(v, null, 2); };
                    const run = (fn) => async () => {
                      try { await AndroidBridge.ready(); show(await fn()); }
                      catch (e) { show(`${'$'}{e.code || 'ERROR'}: ${'$'}{e.message}`); }
                    };
                    document.getElementById('bCaps').onclick = run(() => AndroidBridge.device.getCapabilities());
                    document.getElementById('bInfo').onclick = run(() => AndroidBridge.device.getInfo());
                    document.getElementById('bBat').onclick = run(async () => ({
                      battery: await AndroidBridge.device.getBattery(),
                      network: await AndroidBridge.device.getNetwork()
                    }));
                    document.getElementById('bVib').onclick = run(() => AndroidBridge.haptics.success());
                    document.getElementById('bClip').onclick = run(async () => {
                      await AndroidBridge.clipboard.writeText('HTML APK Studio OK ' + Date.now());
                      return { readBack: await AndroidBridge.clipboard.readText() };
                    });
                    document.getElementById('bPref').onclick = run(async () => {
                      await AndroidBridge.preferences.set('diagCount', (await AndroidBridge.preferences.get('diagCount') || 0) + 1);
                      return { keys: await AndroidBridge.preferences.keys(), val: await AndroidBridge.preferences.get('diagCount') };
                    });
                    document.getElementById('bDlg').onclick = run(() => AndroidBridge.dialog.prompt({ title: 'Test', message: 'Zadej text:', defaultValue: 'Ahoj' }));
                    document.getElementById('bHttp').onclick = run(() => AndroidBridge.http.get('https://example.com/', { responseType: 'text' }));
                  </script>
                </body>
                </html>
            """.trimIndent()
        )
    )
}
