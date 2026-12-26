package com.raphael.androidwebcambridge.bridge

object BridgeHtmlAssets {
    fun obsBridgePage(accessToken: String): String =
        """
        <!doctype html>
        <html>
          <head>
            <title>OBS Tally Bridge</title>
            <style>
              body { margin: 0; background: #000; overflow: hidden; font-family: 'Segoe UI', sans-serif; color: #fff; }
              #tally-ui { position: absolute; top: 12px; left: 12px; display: flex; align-items: center; gap: 10px; z-index: 100; pointer-events: none; }
              #dot { width: 16px; height: 16px; border-radius: 50%; background: #444; border: 2px solid #fff; box-shadow: 0 0 10px rgba(0,0,0,0.8); }
              #status-text { font-size: 11px; font-weight: 900; text-transform: uppercase; text-shadow: 0 1px 4px #000; letter-spacing: 0.1em; }
              
              .program #dot { background: #ff4444; box-shadow: 0 0 20px #ff4444; }
              .preview #dot { background: #ffcc00; box-shadow: 0 0 20px #ffcc00; }
              .idle #dot { background: #4ade80; }
            </style>
          </head>
          <body id="body-node" class="idle">
            <div id="tally-ui">
                <div id="dot"></div>
                <div id="status-text">BRIDGE READY</div>
            </div>
            <img src="/stream.mjpg?token=__ACCESS_TOKEN__" style="width: 100vw; height: 100vh; object-fit: contain;" />
            <script>
              let _isVisible = false;
              let _isActive = false;
              let _lastSent = null;
              let _debounce = null;

              function applyUi(stateStr) {
                const node = document.getElementById('body-node');
                const txt = document.getElementById('status-text');
                if (stateStr === 'PROGRAM') {
                  node.className = 'program'; txt.textContent = 'LIVE (ON AIR)';
                } else if (stateStr === 'PREVIEW') {
                  node.className = 'preview'; txt.textContent = 'OBS PREVIEW';
                } else {
                  node.className = 'idle'; txt.textContent = 'REMOTE';
                }
              }

              // ponytail: OBS events are the only tally truth; client count must not force PROGRAM
              function report() {
                const state = _isActive ? 'PROGRAM' : (_isVisible ? 'PREVIEW' : 'IDLE');

                applyUi(state);

                // debounce network updates to avoid spamming the phone
                if (_debounce) clearTimeout(_debounce);
                _debounce = setTimeout(() => {
                  if (_lastSent !== state) {
                    fetch('/api/tally?token=__ACCESS_TOKEN__&tallyState=' + state + '&_t=' + Date.now()).catch(() => {});
                    _lastSent = state;
                  }
                  _debounce = null;
                }, 300);
              }

              window.addEventListener('obsSourceVisibleOn', () => { _isVisible = true; report(); });
              window.addEventListener('obsSourceVisibleOff', () => { _isVisible = false; report(); });
              window.addEventListener('obsSourceActiveOn', () => { _isActive = true; report(); });
              window.addEventListener('obsSourceActiveOff', () => { _isActive = false; report(); });
              
              if (window.obsstudio) {
                window.obsstudio.onActiveChange((a) => { _isActive = a; report(); });
                if (typeof window.obsstudio.getVisibility === 'function') {
                  _isVisible = window.obsstudio.getVisibility();
                }
              }

              setInterval(report, 2500);
              report();
            </script>
          </body>
        </html>
        """.trimIndent().replace("__ACCESS_TOKEN__", accessToken)

    fun landingPage(accessToken: String): String =
        """
        <!doctype html>
        <html>
          <head><meta name="viewport" content="width=device-width, initial-scale=1"><title>StreamCam Pro</title></head>
          <body style="font-family:sans-serif;padding:24px;background:#081018;color:#eff6ff;">
            <h1>StreamCam Pro</h1>
            <p>Open <a href="/dashboard?token=__ACCESS_TOKEN__" style="color:#4ade80">/dashboard</a> for controls.</p>
            <p>OBS browser source URL: <code>/stream.mjpg?token=__ACCESS_TOKEN__</code></p>
          </body>
        </html>
        """.trimIndent().replace("__ACCESS_TOKEN__", accessToken)

    fun dashboardPage(accessToken: String): String =
        """
        <!doctype html>
        <html>
          <head>
            <meta charset="utf-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1" />
            <title>Webcam Bridge Dashboard</title>
            <style>
              :root { --bg: #0b0f14; --card: #151a21; --accent: #4ade80; --text: #eff6ff; --sub: #94a3b8; --border: rgba(255,255,255,0.1); }
              body { margin: 0; font-family: -apple-system, system-ui, sans-serif; background: var(--bg); color: var(--text); -webkit-font-smoothing: antialiased; overflow-x: hidden; }
              
              .dashboard-layout { display: grid; grid-template-columns: 320px 1fr 320px; height: 100vh; gap: 0; }
              
              .sidebar { background: var(--card); border-right: 1px solid var(--border); padding: 24px; overflow-y: auto; display: flex; flex-direction: column; gap: 24px; }
              .sidebar-right { border-right: 0; border-left: 1px solid var(--border); }
              
              .main-view { padding: 40px; display: flex; flex-direction: column; align-items: center; justify-content: center; background: var(--bg); position: relative; }
              
              header { position: absolute; top: 24px; left: 40px; right: 40px; display: flex; justify-content: space-between; align-items: flex-start; pointer-events: none; z-index: 20; }
              h1 { margin: 0; font-size: 20px; font-weight: 600; letter-spacing: -0.02em; pointer-events: auto; }
              .status-line { color: var(--sub); font-size: 13px; margin-top: 4px; pointer-events: auto; }
              .live-badge { background: #ef4444; color: white; padding: 2px 8px; border-radius: 4px; font-size: 11px; font-weight: 700; text-transform: uppercase; margin-right: 8px; display: none; }
              
              .preview-container { width: 100%; max-width: 1200px; aspect-ratio: 16/9; background: #000; border-radius: 12px; overflow: hidden; border: 1px solid var(--border); position: relative; display: flex; align-items: center; justify-content: center; box-shadow: 0 20px 50px rgba(0,0,0,0.5); }
              .preview-img { width: 100%; height: 100%; object-fit: fill; pointer-events: none; }
              .preview-container.wb-picking { cursor: crosshair; }
              .wb-picker-hint { display: none; position: absolute; z-index: 5; top: 12px; left: 50%; transform: translateX(-50%); padding: 8px 12px; border-radius: 6px; background: rgba(0,0,0,0.75); color: var(--text); font-size: 12px; pointer-events: none; white-space: nowrap; }
              .preview-container.wb-picking .wb-picker-hint, .preview-container.wb-feedback .wb-picker-hint { display: block; }
              
              h2 { margin: 0 0 16px; font-size: 12px; font-weight: 700; color: var(--sub); text-transform: uppercase; letter-spacing: 0.1em; }
              .control-group { margin-bottom: 20px; }
              .control-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
              label { font-size: 13px; font-weight: 500; color: var(--sub); }
              .value { font-family: monospace; font-size: 12px; color: var(--accent); }
              
              input[type=range] { -webkit-appearance: none; width: 100%; background: transparent; margin: 10px 0; }
              input[type=range]::-webkit-slider-runnable-track { width: 100%; height: 4px; cursor: pointer; background: rgba(255,255,255,0.1); border-radius: 2px; }
              input[type=range]::-webkit-slider-thumb { height: 16px; width: 16px; border-radius: 50%; background: #fff; cursor: pointer; -webkit-appearance: none; margin-top: -6px; }
              
              button { background: rgba(255,255,255,0.05); border: 1px solid var(--border); color: var(--text); padding: 8px; border-radius: 6px; cursor: pointer; font-size: 12px; font-weight: 500; transition: all 0.2s; }
              button.active { background: var(--accent); color: #000; border-color: var(--accent); }
              select { width: 100%; background: rgba(255,255,255,0.05); border: 1px solid var(--border); color: var(--text); padding: 8px; border-radius: 6px; font-size: 13px; }
              .preset-row{display:flex;flex-wrap:wrap;gap:8px}
              .preset-btn{background:rgba(255,255,255,0.05);border:1px solid var(--border);color:var(--text);padding:6px 10px;border-radius:6px;cursor:pointer;font-size:12px;white-space:nowrap}
              .preset-btn:hover{background:rgba(255,255,255,0.1)}
              .ctx-item{padding:8px 16px;font-size:12px;cursor:pointer;color:var(--text)}
              .ctx-item:hover{background:rgba(255,255,255,0.05)}
              
              .ptt-bar { width: 100%; max-width: 1200px; margin: 0 auto; display: flex; align-items: center; gap: 12px; padding: 8px 0; }
              .ptt-btn { flex-shrink: 0; width: 120px; height: 36px; border-radius: 8px; border: 1px solid var(--border); background: rgba(255,255,255,0.05); color: var(--text); font-size: 13px; font-weight: 600; cursor: pointer; transition: all 0.15s; user-select: none; -webkit-user-select: none; }
              .ptt-btn:active, .ptt-btn.active { background: #ef4444; border-color: #ef4444; color: #fff; }
              .ptt-status { font-size: 12px; color: var(--sub); }
              .ptt-operator { font-size: 12px; color: var(--accent); margin-left: auto; }

              .framing-area { width: 100%; aspect-ratio: 16/9; background: #050505; border-radius: 8px; position: relative; cursor: crosshair; overflow: hidden; border: 1px solid var(--border); }
              .framing-target { position: absolute; border: 1px solid var(--accent); background: rgba(74, 222, 128, 0.05); pointer-events: none; transform: translate(-50%, -50%); transition: all 0.1s; }
              .zoom-v-wrap { height: 140px; display: flex; align-items: center; justify-content: center; }
              .zoom-v-slider { -webkit-appearance: slider-vertical; width: 8px; height: 100%; }
              
              .face-overlay-container { position: absolute; top: 0; left: 0; width: 100%; height: 100%; pointer-events: none; display: flex; align-items: center; justify-content: center; }
              .face-overlay-inner { position: relative; }
              .face-box { position: absolute; border: 1px solid var(--accent); background: rgba(74, 222, 128, 0.05); border-radius: 4px; cursor: pointer; pointer-events: auto; transition: all 0.15s; }
              .face-box.selected { border-color: #fff; border-width: 2px; box-shadow: 0 0 15px rgba(255,255,255,0.5); }

              @media (max-width: 1100px) {
                .dashboard-layout { grid-template-columns: 1fr; height: auto; }
                .sidebar { border: 0; border-bottom: 1px solid var(--border); }
                .main-view { padding: 20px; }
              }
            </style>
          </head>
          <body>
            <div class="dashboard-layout">
              <aside class="sidebar">
                <section>
                  <div class="control-header">
                    <h2>Framing</h2>
                    <button id="btn-FOLLOW" style="padding:2px 8px;font-size:10px">Follow Faces</button>
                  </div>
                  <div style="display:flex; gap:12px">
                    <div class="framing-area" id="framingArea" style="flex:1" tabindex="0">
                      <div class="framing-target" id="framingTarget"></div>
                    </div>
                    <div class="zoom-v-wrap">
                      <input id="zoom" type="range" min="1" max="10" step="0.1" value="1" class="zoom-v-slider" />
                    </div>
                  </div>
                  <div class="control-header" style="margin-top:8px">
                    <label>Zoom Level</label>
                    <span class="value" id="zoomVal">1.0x</span>
                  </div>
                  <div class="control-header" style="margin-top:12px">
                    <label for="followStrength">Follow Strength</label>
                    <span class="value" id="followStrengthVal">70%</span>
                  </div>
                  <input id="followStrength" type="range" min="0.1" max="1" step="0.05" value="0.7" aria-label="Follow strength; lower is smoother, higher is faster" />
                  <div style="font-size:11px;color:var(--sub)">Lower is smoother; higher keeps up with faster movement.</div>
                </section>

                <section>
                  <div class="control-header">
                    <h2>Focus</h2>
                    <button id="btn-AF" style="padding:2px 8px;font-size:10px">Auto</button>
                  </div>
                  <span class="value" id="focusVal" style="display:block; margin-bottom:8px">Infinity</span>
                  <input id="f-slider" type="range" min="0" max="10" step="0.1" value="0" />
                </section>

                <section>
                  <h2>Lens</h2>
                  <select id="lensSelect"><option value="">Loading...</option></select>
                </section>

                <section>
                  <h2>Preset Positions</h2>
                  <div class="preset-row" id="presetRow"></div>
                  <button id="savePreset" style="margin-top:8px;width:100%">+ Save Current</button>
                </section>
              </aside>

              <main class="main-view">
                <header>
                  <div>
                    <h1>StreamCam Pro</h1>
                    <div class="status-line">
                      <span id="live" class="live-badge">Live</span>
                      <span id="status">Connecting...</span>
                      <span id="battery" style="margin-left:auto;font-size:11px;color:var(--sub)">—</span>
                    </div>
                  </div>
                </header>

                <div class="ptt-bar">
                  <button id="pttBtn" class="ptt-btn">Hold to Speak</button>
                  <span id="pttStatus" class="ptt-status"></span>
                  <span id="operatorStatus" class="ptt-operator"></span>
                </div>

                <div class="preview-container" id="previewContainer">
                  <img src="/stream.mjpg?token=__ACCESS_TOKEN__" class="preview-img" id="streamImg" alt="Live Preview" />
                  <div class="face-overlay-container">
                    <div id="faceOverlay" class="face-overlay-inner"></div>
                  </div>
                  <div id="whiteBalancePickerHint" class="wb-picker-hint" role="status">Click a bright white or neutral area</div>
                </div>
              </main>

              <aside class="sidebar sidebar-right">
                <section>
                  <h2>Exposure</h2>
                  <div class="control-group">
                    <div class="control-header">
                      <label>ISO</label>
                      <button id="btn-ISO-A" style="padding:2px 8px;font-size:10px">Auto</button>
                    </div>
                    <div class="control-header">
                      <span class="value" id="isoVal">Auto</span>
                    </div>
                    <input id="iso" type="range" min="100" max="3200" step="50" value="200" />
                  </div>

                  <div class="control-group">
                    <div class="control-header">
                      <label>Shutter (ms)</label>
                      <button id="btn-SH-A" style="padding:2px 8px;font-size:10px">Auto</button>
                    </div>
                    <div class="control-header">
                      <span class="value" id="shutterVal">Auto</span>
                    </div>
                    <input id="shutter" type="range" min="1" max="250" step="1" value="60" />
                  </div>

                  <div class="control-group">
                    <div class="control-header">
                      <label>Compensation</label>
                      <span class="value" id="expVal">0</span>
                    </div>
                    <input id="exposure" type="range" min="-6" max="6" step="1" value="0" />
                  </div>

                  <div class="control-group">
                    <div class="control-header">
                      <label for="whiteBalance">White Balance</label>
                      <div style="display:flex;gap:6px">
                        <button id="btn-WB-A" style="padding:2px 8px;font-size:10px">Auto</button>
                        <button id="btn-WB-Pick" type="button" style="padding:2px 8px;font-size:10px">Pick white</button>
                      </div>
                    </div>
                    <div class="control-header">
                      <span class="value" id="whiteBalanceVal">Auto</span>
                    </div>
                    <input id="whiteBalance" type="range" min="2500" max="10000" step="100" value="5500" aria-label="White balance temperature in Kelvin" />
                  </div>
                </section>

                <section>
                  <h2>Output Settings</h2>
                  <div class="control-group">
                    <label>Resolution</label>
                    <select id="resolution" style="margin-top:8px">
                      <option value="P720">720p HD</option>
                      <option value="P1080">1080p Full HD</option>
                      <option value="P1440">1440p QHD</option>
                      <option value="P4K">4K Ultra HD</option>
                    </select>
                  </div>
                  <div class="control-group">
                    <label>Frame Rate</label>
                    <select id="fps" style="margin-top:8px">
                      <option value="24">24 FPS</option>
                      <option value="30">30 FPS</option>
                      <option value="60">60 FPS</option>
                    </select>
                  </div>
                </section>
                  <section style="margin-top:16px">
                    <h2>Relay</h2>
                    <div class="control-group">
                      <label>Laptop / Relay IP</label>
                      <div style="font-size:11px; color:var(--sub); margin-top:4px">Enter the laptop address running the relay, for example <code>http://192.168.1.100:3000</code></div>
                      <div style="display:flex;gap:8px;margin-top:8px">
                        <input id="relayHost" placeholder="http://192.168.1.100:3000" style="flex:1;padding:8px;border-radius:6px;border:1px solid #222;background:transparent;color:var(--text)" />
                        <button id="btn-register-relay">Save</button>
                      </div>
                    </div>
                    <div class="control-group">
                      <label>Relay Auth Token</label>
                      <div style="font-size:11px; color:var(--sub); margin-top:4px">Required by the relay. Stored only on this phone; it is never shown after saving.</div>
                      <div style="display:flex;gap:8px;margin-top:8px">
                        <input id="relayAuthToken" type="password" autocomplete="off" placeholder="RELAY_AUTH_TOKEN" style="flex:1;padding:8px;border-radius:6px;border:1px solid #222;background:transparent;color:var(--text)" />
                        <button id="btn-save-relay-token">Save</button>
                      </div>
                    </div>
                    <div class="control-group">
                      <label>Source Name</label>
                      <div style="font-size:11px; color:var(--sub); margin-top:4px">This is the OBS Browser Source name for this phone, for example <code>phone1</code></div>
                      <div style="display:flex;gap:8px;margin-top:8px">
                        <input id="relaySourceName" placeholder="phone1" style="flex:1;padding:8px;border-radius:6px;border:1px solid #222;background:transparent;color:var(--text)" />
                        <button id="btn-register-relay-source">Save</button>
                      </div>
                      <div id="relay-status" style="font-size:11px; color:var(--accent); margin-top:6px"></div>
                    </div>
                  </section>

                <div style="margin-top:auto; font-size:11px; color:var(--sub); opacity:0.5">
                  OBS Stream URL: <code id="streamUrl" style="user-select:all"></code>
                  <button id="copyStreamUrl" type="button">Copy URL</button>
                  <span id="copyStreamUrlStatus" aria-live="polite"></span>
                </div>
              </aside>
            </div>

            <script>
              const apiUrl = (path) => path + (path.includes('?') ? '&' : '?') + 'token=__ACCESS_TOKEN__';
              const s = async () => (await fetch(apiUrl('/api/state'))).json();
              const push = async (p) => { await fetch(apiUrl('/api/settings') + '&' + new URLSearchParams(p)); };
              let whiteBalancePicking = false;
              const previewContainer = document.getElementById('previewContainer');
              const whiteBalancePickButton = document.getElementById('btn-WB-Pick');
              const whiteBalancePickerHint = document.getElementById('whiteBalancePickerHint');
              const streamImg = document.getElementById('streamImg');
              const whiteBalanceCanvas = document.createElement('canvas');
              const whiteBalanceContext = whiteBalanceCanvas.getContext('2d', { willReadFrequently: true });

              whiteBalancePickButton.onclick = () => {
                whiteBalancePicking = !whiteBalancePicking;
                previewContainer.classList.toggle('wb-picking', whiteBalancePicking);
                whiteBalancePickButton.classList.toggle('active', whiteBalancePicking);
                whiteBalancePickerHint.textContent = 'Click a bright white or neutral area';
              };

              previewContainer.addEventListener('click', async (event) => {
                if (!whiteBalancePicking) return;
                event.preventDefault();
                event.stopPropagation();
                if (!streamImg.complete || !streamImg.naturalWidth || !whiteBalanceContext) {
                  whiteBalancePickerHint.textContent = 'Preview is not ready; click again';
                  return;
                }

                const rect = streamImg.getBoundingClientRect();
                const x = Math.floor((event.clientX - rect.left) / rect.width * streamImg.naturalWidth);
                const y = Math.floor((event.clientY - rect.top) / rect.height * streamImg.naturalHeight);
                if (x < 0 || y < 0 || x >= streamImg.naturalWidth || y >= streamImg.naturalHeight) return;

                whiteBalanceCanvas.width = streamImg.naturalWidth;
                whiteBalanceCanvas.height = streamImg.naturalHeight;
                whiteBalanceContext.drawImage(streamImg, 0, 0);
                const left = Math.max(0, x - 3);
                const top = Math.max(0, y - 3);
                const width = Math.min(7, streamImg.naturalWidth - left);
                const height = Math.min(7, streamImg.naturalHeight - top);
                const pixels = whiteBalanceContext.getImageData(left, top, width, height).data;
                let red = 0, green = 0, blue = 0, count = 0;
                for (let i = 0; i < pixels.length; i += 4) {
                  red += pixels[i];
                  green += pixels[i + 1];
                  blue += pixels[i + 2];
                  count++;
                }
                red = Math.round(red / count);
                green = Math.round(green / count);
                blue = Math.round(blue / count);
                if ((red + green + blue) / 3 < 24 || (red + green + blue) / 3 > 245 || green === 0 || blue === 0) {
                  whiteBalancePickerHint.textContent = 'Choose a brighter white or neutral area';
                  return;
                }

                whiteBalancePicking = false;
                previewContainer.classList.remove('wb-picking');
                whiteBalancePickButton.classList.remove('active');
                previewContainer.classList.add('wb-feedback');
                whiteBalancePickerHint.textContent = 'Applying sampled white balance…';
                try {
                  await push({ whiteBalanceSample: [red, green, blue].join(',') });
                  await updateUI();
                  whiteBalancePickerHint.textContent = 'White balance locked from sample';
                  setTimeout(() => {
                    previewContainer.classList.remove('wb-feedback');
                    whiteBalancePickerHint.textContent = 'Click a bright white or neutral area';
                  }, 1800);
                } catch (_) {
                  whiteBalancePickerHint.textContent = 'Could not apply white balance; try again';
                  setTimeout(() => previewContainer.classList.remove('wb-feedback'), 2500);
                }
              }, true);

              document.getElementById('copyStreamUrl').addEventListener('click', async () => {
                const text = document.getElementById('streamUrl').textContent.trim();
                if (!text) return;
                const status = document.getElementById('copyStreamUrlStatus');
                try {
                  if (navigator.clipboard && window.isSecureContext) {
                    await navigator.clipboard.writeText(text);
                  } else {
                    const input = document.createElement('textarea');
                    input.value = text;
                    input.style.position = 'fixed';
                    input.style.opacity = '0';
                    document.body.appendChild(input);
                    input.select();
                    const copied = document.execCommand('copy');
                    input.remove();
                    if (!copied) throw new Error('Copy unavailable');
                  }
                  status.textContent = 'Copied';
                } catch (_) {
                  status.textContent = 'Select and copy the URL';
                }
              });
              let latestSettings = null;
              
              let lastLocalInteraction = 0;
              let pendingParams = {};
              let debounceTimer = null;
              // ponytail: simple 30ms debounce instead of throttle
              const throttledPush = (params) => {
                pendingParams = { ...pendingParams, ...params };
                lastLocalInteraction = Date.now();
                if (debounceTimer) clearTimeout(debounceTimer);
                debounceTimer = setTimeout(() => { push(pendingParams); pendingParams = {}; debounceTimer = null; }, 30);
              };

              const updateUI = async () => {
                const now = Date.now();
                const state = await s();
                const streamUrlEl = document.getElementById('streamUrl');
                if (streamUrlEl) streamUrlEl.textContent = state.streamUrl || '';
                const set = state.settings;
                latestSettings = set;
                
                document.getElementById('status').textContent = state.statusMessage;
                document.getElementById('live').style.display = state.streaming ? 'inline' : 'none';
                const opEl=document.getElementById('operatorStatus');
                if(opEl)opEl.textContent=state.operatorSpeaking?'Operator speaking':'Operator: idle';
                const batEl=document.getElementById('battery');
                if(batEl)batEl.textContent=state.batteryLevel>=0?state.batteryLevel+'%':'—';
                
                const isInteracting = document.activeElement?.type === 'range' || (now - lastLocalInteraction) < 3000;

                if (!isInteracting) {
                  document.getElementById('zoom').value = set.zoomRatio;
                  document.getElementById('zoomVal').textContent = set.zoomRatio.toFixed(1) + 'x';
                  const followStrength = set.faceFollowStrength ?? 0.7;
                  document.getElementById('followStrength').value = followStrength;
                  document.getElementById('followStrengthVal').textContent = Math.round(followStrength * 100) + '%';
                  
                  const target = document.getElementById('framingTarget');
                  const z = set.zoomRatio;
                  target.style.width = (100 / z) + '%';
                  target.style.height = (100 / z) + '%';
                  target.style.left = (50 + (set.panX * 50 * (1 - 1/z))) + '%';
                  target.style.top = (50 + (set.panY * 50 * (1 - 1/z))) + '%';

                  document.getElementById('btn-FOLLOW').className = set.faceFollowEnabled ? 'active' : '';
                  
                  const overlay = document.getElementById('faceOverlay');
                  
                  if (streamImg.complete) {
                    overlay.style.width = streamImg.clientWidth + 'px';
                    overlay.style.height = streamImg.clientHeight + 'px';
                  }

                  overlay.innerHTML = '';
                  state.detectedFaces.forEach(face => {
                    const box = document.createElement('div');
                    box.className = 'face-box' + (state.selectedFaceId === face.id ? ' selected' : '');
                    
                    const px = set.panX;
                    const py = set.panY;
                    
                    const screenX = (face.x - (0.5 + px * 0.5 * (1 - 1/z))) * z;
                    const screenY = (face.y - (0.5 + py * 0.5 * (1 - 1/z))) * z;
                    const screenW = face.width * z;
                    const screenH = face.height * z;

                    if (screenX > -0.1 && screenX < 1.1 && screenY > -0.1 && screenY < 1.1) {
                        box.style.left = ((screenX - screenW/2) * 100) + '%';
                        box.style.top = ((screenY - screenH/2) * 100) + '%';
                        box.style.width = (screenW * 100) + '%';
                        box.style.height = (screenH * 100) + '%';
                        box.onclick = (e) => {
                            e.stopPropagation();
                            push({ selectedFaceId: face.id, faceFollowEnabled: "true" }).then(updateUI);
                        };
                        overlay.appendChild(box);
                    }
                  });

                  document.getElementById('f-slider').value = set.focusDistanceDiopters;
                  const dist = set.focusDistanceDiopters > 0 ? (1/set.focusDistanceDiopters).toFixed(2) + 'm' : 'Infinity';
                  document.getElementById('focusVal').textContent = set.focusAuto ? 'AF Active' : dist;
                  document.getElementById('btn-AF').className = set.focusAuto ? 'active' : '';
                  
                  document.getElementById('exposure').value = set.exposureCompensation;
                  const isManualExp = set.iso > 0 && set.shutterSpeedMs > 0;
                  document.getElementById('expVal').textContent = isManualExp ? 'Manual Lock' : (set.exposureCompensation > 0 ? '+' + set.exposureCompensation : set.exposureCompensation);
                  document.getElementById('exposure').style.opacity = isManualExp ? "0.3" : "1.0";
                  document.getElementById('exposure').disabled = isManualExp;

                  document.getElementById('iso').value = set.iso || 200;
                  document.getElementById('isoVal').textContent = set.iso > 0 ? set.iso : 'Auto';
                  document.getElementById('btn-ISO-A').className = set.iso === 0 ? 'active' : '';
                  
                  document.getElementById('shutter').value = set.shutterSpeedMs || 60;
                  document.getElementById('shutterVal').textContent = set.shutterSpeedMs > 0 ? set.shutterSpeedMs + 'ms' : 'Auto';
                  document.getElementById('btn-SH-A').className = set.shutterSpeedMs === 0 ? 'active' : '';

                  document.getElementById('whiteBalance').value = set.whiteBalanceKelvin || 5500;
                  document.getElementById('whiteBalanceVal').textContent = set.whiteBalanceKelvin > 0 ? set.whiteBalanceKelvin + ' K' : 'Auto';
                  document.getElementById('btn-WB-A').className = set.whiteBalanceKelvin === 0 ? 'active' : '';
                }

                document.getElementById('resolution').value = set.resolutionPreset;
                document.getElementById('fps').value = set.frameRate;

                const lns=document.getElementById('lensSelect');
                if(lns&&state.availableLenses){
                  lns.innerHTML='<option value="">—</option>'+state.availableLenses.map(l=>'<option value="'+(l.cameraId||'')+'">'+(l.label||l.cameraId||'?')+(l.aperture?' f/'+l.aperture:'')+' · '+(l.megapixels||'')+'MP'+(l.focalLengthMm?' '+l.focalLengthMm.toFixed(1)+'mm':'')+'</option>').join('');
                  if(set.selectedCameraId)lns.value=set.selectedCameraId;
                }

                const relayHostInput = document.getElementById('relayHost');
                const relaySrcInput = document.getElementById('relaySourceName');
                if (relayHostInput && !relayHostInput.matches(':focus')) relayHostInput.value = state.relayHost || '';
                if (relaySrcInput && !relaySrcInput.matches(':focus')) relaySrcInput.value = state.relaySourceName || '';
                const statusEl = document.getElementById('relay-status');
                if (statusEl) statusEl.textContent = state.relayDiscoveryStatus || '';
              };

              document.getElementById('btn-AF').onpointerdown = (event) => {
                event.preventDefault();
                event.stopPropagation();
                const isAuto = latestSettings?.focusAuto ?? false;
                push({ focusAuto: isAuto ? "false" : "true" }).then(updateUI);
              };

              document.getElementById('btn-FOLLOW').onpointerdown = (event) => {
                event.preventDefault();
                event.stopPropagation();
                const active = latestSettings?.faceFollowEnabled ?? false;
                push({ faceFollowEnabled: !active }).then(updateUI);
              };

              document.getElementById('btn-ISO-A').onpointerdown = (event) => {
                event.preventDefault();
                event.stopPropagation();
                const isAuto = (latestSettings?.iso ?? 0) === 0;
                push({ iso: isAuto ? "200" : "0" }).then(updateUI);
              };

              document.getElementById('btn-SH-A').onpointerdown = (event) => {
                event.preventDefault();
                event.stopPropagation();
                const isAuto = (latestSettings?.shutterSpeedMs ?? 0) === 0;
                push({ shutterSpeedMs: isAuto ? "60" : "0" }).then(updateUI);
              };

              zoom.oninput = () => { 
                const z = Number(zoom.value);
                zoomVal.textContent = z.toFixed(1) + 'x';
                const target = document.getElementById('framingTarget');
                target.style.width = (100 / z) + '%';
                target.style.height = (100 / z) + '%';
                throttledPush({ zoomRatio: zoom.value });
              };
              zoom.addEventListener('keydown', (e) => {
                const step = e.shiftKey ? 1.0 : 0.1;
                const val = parseFloat(zoom.value);
                let next = val;
                if (e.key === 'ArrowUp' || e.key === 'ArrowRight') next = Math.min(10, val + step);
                else if (e.key === 'ArrowDown' || e.key === 'ArrowLeft') next = Math.max(1, val - step);
                else return;
                e.preventDefault();
                zoom.value = next;
                zoomVal.textContent = next.toFixed(1) + 'x';
                throttledPush({ zoomRatio: next });
              });

              const followStrength = document.getElementById('followStrength');
              followStrength.oninput = () => {
                const strength = Number(followStrength.value);
                document.getElementById('followStrengthVal').textContent = Math.round(strength * 100) + '%';
                throttledPush({ faceFollowStrength: strength });
              };
              
              const framingArea = document.getElementById('framingArea');
              const handleFraming = (e) => {
                e.preventDefault();
                const rect = framingArea.getBoundingClientRect();
                const clientX = e.touches ? e.touches[0].clientX : e.clientX;
                const clientY = e.touches ? e.touches[0].clientY : e.clientY;
                
                const x = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
                const y = Math.max(0, Math.min(1, (clientY - rect.top) / rect.height));
                
                let z = Number(zoom.value);
                if (z <= 1.05) {
                    z = 1.2; 
                    zoom.value = z;
                    zoomVal.textContent = "1.2x";
                }
                
                const panX = ((x - 0.5) * 2) / (1 - 1/z);
                const panY = ((y - 0.5) * 2) / (1 - 1/z);
                
                const target = document.getElementById('framingTarget');
                target.style.left = (x * 100) + '%';
                target.style.top = (y * 100) + '%';

                throttledPush({ panX: panX.toFixed(3), panY: panY.toFixed(3), zoomRatio: z });
              };
              
              framingArea.addEventListener('mousedown', (e) => { handleFraming(e); window.addEventListener('mousemove', handleFraming); });
              window.addEventListener('mouseup', () => { window.removeEventListener('mousemove', handleFraming); });
              
              framingArea.addEventListener('touchstart', (e) => { handleFraming(e); framingArea.addEventListener('touchmove', handleFraming); }, {passive: false});
              framingArea.addEventListener('touchend', () => { framingArea.removeEventListener('touchmove', handleFraming); });
              framingArea.addEventListener('keydown', (e) => {
                const step = e.shiftKey ? 0.10 : 0.02;
                const set = latestSettings || {};
                let px = set.panX || 0, py = set.panY || 0;
                if (e.key === 'ArrowUp') py = Math.max(-1, py - step);
                else if (e.key === 'ArrowDown') py = Math.min(1, py + step);
                else if (e.key === 'ArrowLeft') px = Math.max(-1, px - step);
                else if (e.key === 'ArrowRight') px = Math.min(1, px + step);
                else return;
                e.preventDefault();
                // ponytail: snap via re-centering rather than full click compute
                const z = parseFloat(zoom.value);
                const x = 0.5 + (px / 2) * (1 - 1/z);
                const y = 0.5 + (py / 2) * (1 - 1/z);
                document.getElementById('framingTarget').style.left = (x * 100) + '%';
                document.getElementById('framingTarget').style.top = (y * 100) + '%';
                throttledPush({ panX: px.toFixed(3), panY: py.toFixed(3) });
              });

              const fSlider = document.getElementById('f-slider');
              fSlider.oninput = () => { 
                const d = parseFloat(fSlider.value);
                const val = d > 0 ? (1/d).toFixed(2) + 'm' : 'Infinity';
                document.getElementById('focusVal').textContent = val;
                push({ focusDistanceDiopters: fSlider.value, focusAuto: "false" });
                lastLocalInteraction = Date.now();
              };

              exposure.oninput = () => { 
                const val = exposure.value > 0 ? '+' + exposure.value : exposure.value;
                expVal.textContent = val;
                throttledPush({ exposureCompensation: exposure.value });
              };

              iso.oninput = () => { 
                isoVal.textContent = iso.value;
                throttledPush({ iso: iso.value });
              };

              shutter.oninput = () => { 
                shutterVal.textContent = shutter.value > 0 ? shutter.value + 'ms' : 'Auto';
                throttledPush({ shutterSpeedMs: shutter.value });
              };

              const whiteBalance = document.getElementById('whiteBalance');
              const whiteBalanceVal = document.getElementById('whiteBalanceVal');
              const whiteBalanceAuto = document.getElementById('btn-WB-A');
              whiteBalance.oninput = () => {
                whiteBalanceVal.textContent = whiteBalance.value + ' K';
                whiteBalanceAuto.className = '';
                throttledPush({ whiteBalanceKelvin: whiteBalance.value });
              };
              whiteBalanceAuto.onclick = () => {
                whiteBalanceVal.textContent = 'Auto';
                whiteBalanceAuto.className = 'active';
                push({ whiteBalanceKelvin: 0 }).then(updateUI);
              };

              resolution.onchange = () => push({ resolutionPreset: resolution.value });
              fps.onchange = () => push({ frameRate: fps.value });

              document.getElementById('lensSelect').onchange=()=>{const v=document.getElementById('lensSelect').value;if(v)push({selectedCameraId:v}).then(updateUI)};

              const PRK='cam_presets';
              const PROW=document.getElementById('presetRow');
              function loadP(){try{return JSON.parse(localStorage.getItem(PRK))||[]}catch(e){return[]}}
              function saveP(p){localStorage.setItem(PRK,JSON.stringify(p))}
              function renderP(){
                if(!PROW)return;
                const p=loadP();
                PROW.innerHTML=p.map((x,i)=>'<div class="preset-btn" data-idx="'+i+'">'+(x.n||'Pos '+(i+1))+'</div>').join('');
                PROW.querySelectorAll('.preset-btn').forEach(b=>{b.onclick=()=>{
                  const snap=loadP()[parseInt(b.dataset.idx)];
                  if(!snap)return;
                  const q={};['zoomRatio','focusDistanceDiopters','iso','shutterSpeedMs','exposureCompensation','whiteBalanceKelvin','resolutionPreset','frameRate','selectedCameraId','panX','panY','faceFollowEnabled','faceFollowStrength'].forEach(k=>{if(snap[k]!==undefined)q[k]=snap[k]});
                  push(q).then(updateUI);
                };b.oncontextmenu=(e)=>{
                  e.preventDefault();
                  const idx=parseInt(b.dataset.idx);
                  const all=loadP();
                  const cur=all[idx];if(!cur)return;
                  document.querySelectorAll('.ctx-menu').forEach(m=>m.remove());
                  const m=document.createElement('div');
                  m.className='ctx-menu';m.style.cssText='position:fixed;z-index:999;background:#151a21;border:1px solid rgba(255,255,255,.1);border-radius:8px;padding:4px 0;top:'+e.clientY+'px;left:'+e.clientX+'px';
                  m.innerHTML='<div class="ctx-item" data-act="update">Update to current</div><div class="ctx-item" data-act="delete">Delete</div>';
                  m.onclick=(ev)=>{
                    const act=ev.target.dataset.act;
                    if(act==='delete'){all.splice(idx,1);saveP(all);renderP()}
                    if(act==='update'){
                      const snap={},cur=latestSettings||{};
                      ['zoomRatio','focusDistanceDiopters','iso','shutterSpeedMs','exposureCompensation','whiteBalanceKelvin','resolutionPreset','frameRate','selectedCameraId','panX','panY','faceFollowEnabled','faceFollowStrength'].forEach(k=>{if(cur[k]!==undefined)snap[k]=cur[k]});
                      all[idx]={...cur,...snap};saveP(all);renderP();
                    }
                    m.remove();
                  };
                  document.body.appendChild(m);
                  document.addEventListener('click',()=>m.remove(),{once:true});
                }});              }
              document.getElementById('savePreset').onclick=()=>{
                const n=prompt('Preset name:');if(!n)return;
                const p=loadP(),s={};const cur=latestSettings||{};['zoomRatio','focusDistanceDiopters','iso','shutterSpeedMs','exposureCompensation','whiteBalanceKelvin','resolutionPreset','frameRate','selectedCameraId','panX','panY','faceFollowEnabled','faceFollowStrength'].forEach(k=>{if(cur[k]!==undefined)s[k]=cur[k]});
                p.push({n,...s});saveP(p);renderP();
              };

              document.getElementById('btn-register-relay').onclick = () => {
                const val = document.getElementById('relayHost').value;
                if (!val) return alert('Enter relay host');
                document.getElementById('relay-status').textContent = 'Connecting...';
                push({ relayHost: val }).then(() => document.getElementById('relay-status').textContent = 'Relay host saved');
              };

              document.getElementById('btn-save-relay-token').onclick = () => {
                const val = document.getElementById('relayAuthToken').value;
                if (!val) return alert('Enter relay auth token');
                push({ relayAuthToken: val }).then(() => {
                  document.getElementById('relayAuthToken').value = '';
                  document.getElementById('relay-status').textContent = 'Relay token saved';
                });
              };

              document.getElementById('btn-register-relay-source').onclick = () => {
                const val = document.getElementById('relaySourceName').value;
                if (!val) return alert('Enter source name');
                document.getElementById('relay-status').textContent = 'Registering...';
                push({ relaySourceName: val }).then(() => document.getElementById('relay-status').textContent = 'Source name saved');
              };

              // ponytail: sequential AudioBufferSourceNode scheduling, ring buffer if glitches persist
              let ac = null, nextTime = 0, pttStream = null, pttNode = null, audioSendChain = Promise.resolve();
              const audioEs = new EventSource(apiUrl('/api/audio/out'));
              audioEs.onmessage = e => {
                if (pttNode) return; // ponytail: skip own echo while transmitting
                (ac || (ac = new AudioContext({sampleRate:44100}))).resume();
                const raw = atob(e.data), len = raw.length;
                const view = new Uint8Array(len);
                for (let i = 0; i < len; i++) view[i] = raw.charCodeAt(i);
                const pcm = new Int16Array(view.buffer), flt = new Float32Array(pcm.length);
                for (let i = 0; i < pcm.length; i++) flt[i] = pcm[i] / 32768;
                const ab = ac.createBuffer(1, flt.length, 44100);
                ab.copyToChannel(flt, 0);
                const src = ac.createBufferSource();
                src.buffer = ab; src.connect(ac.destination);
                const now = ac.currentTime;
                if (nextTime < now) nextTime = now;
                src.start(nextTime);
                nextTime += ab.duration;
              };

              const pttBtn = document.getElementById('pttBtn');
              const pttStatus = document.getElementById('pttStatus');
              let activePress = null;
              pttBtn.onpointerdown = async (press) => {
                press.preventDefault();
                if (activePress) return;
                activePress = press;
                try {
                  pttBtn.setPointerCapture(press.pointerId);
                  ac = ac || new AudioContext({sampleRate:44100});
                  await ac.resume();
                  if (activePress !== press) return;
                  const stream = await navigator.mediaDevices.getUserMedia({audio:true});
                  if (activePress !== press) {
                    stream.getTracks().forEach(track => track.stop());
                    return;
                  }
                  pttStream = stream;
                  pttBtn.classList.add('active');
                  pttBtn.textContent = 'Speaking...';
                  pttStatus.textContent = 'Release to stop';
                  const src = ac.createMediaStreamSource(stream);
                  pttNode = ac.createScriptProcessor(4096, 1, 1);
                  pttNode.onaudioprocess = (ev) => {
                    ev.outputBuffer.getChannelData(0).fill(0); // ponytail: prevent feedback
                    const input = ev.inputBuffer.getChannelData(0);
                    const pcm = new Int16Array(input.length);
                    for (let i = 0; i < input.length; i++) pcm[i] = Math.max(-32768, Math.min(32767, input[i] * 32768 * 1.5)); // ponytail: apply gain
                    const bytes = new Uint8Array(pcm.buffer);
                    const packet = encodeURIComponent(btoa(String.fromCharCode(...bytes)));
                    audioSendChain = audioSendChain
                      .then(() => activePress === press && fetch(apiUrl('/api/audio/in') + '&d=' + packet))
                      .catch(e => console.error('audio-send', e));
                  };
                  src.connect(pttNode); pttNode.connect(ac.destination);
                } catch (error) {
                  if (activePress !== press) return;
                  stopPtt();
                  pttStatus.textContent = 'Mic unavailable';
                  console.error('PTT error', error);
                }
              };
              function stopPtt() {
                if (!activePress) return;
                activePress = null;
                pttNode?.disconnect(); pttNode = null;
                pttStream?.getTracks().forEach(t => t.stop()); pttStream = null;
                pttBtn.classList.remove('active'); pttBtn.textContent = 'Hold to Speak'; pttStatus.textContent = '';
              }
              pttBtn.onpointerup = pttBtn.onpointercancel = pttBtn.onlostpointercapture = event => {
                if (event.pointerId === activePress?.pointerId) stopPtt();
              };
              window.addEventListener('blur', stopPtt);

              setInterval(updateUI, 4000);
              updateUI();
              renderP();
            </script>
          </body>
        </html>
        """.trimIndent().replace("__ACCESS_TOKEN__", accessToken)
}
