/**
 * Role-strict AI Site Search & Gemini Chatbot Widget (Bottom-Left Floating Box)
 */
import auth from '../core/auth.js';

const KEY_STORAGE = 'pa_gemini_api_key_v2';
const LEGACY_KEY_STORAGE = 'pa_gemini_api_key_v1';
const STYLE_STORAGE = 'pa_ai_response_style_v1';

const ICONS = {
  sparkles: '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3l1.9 5.8a2 2 0 0 0 1.3 1.3L21 12l-5.8 1.9a2 2 0 0 0-1.3 1.3L12 21l-1.9-5.8a2 2 0 0 0-1.3-1.3L3 12l5.8-1.9a2 2 0 0 0 1.3-1.3Z"/></svg>',
  gear: '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06A1.65 1.65 0 0 0 4.68 15a1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06A1.65 1.65 0 0 0 9 4.68a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06A1.65 1.65 0 0 0 19.4 9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z"/></svg>',
  trash: '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M19 6l-1 14H6L5 6"/></svg>',
  close: '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M18 6 6 18"/><path d="m6 6 12 12"/></svg>',
  send: '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m22 2-7 20-4-9-9-4Z"/><path d="M22 2 11 13"/></svg>'
};

class AiAssistantWidget {
  constructor() {
    this.mounted = false;
    this.isOpen = false;
    this.isBusy = false;
    this.serverKeyConfigured = false;
    this.modelName = 'gemini-3.5-flash-lite';
    this.role = 'STUDENT';
    this.history = [];
  }

  init() {
    if (this.mounted) return;
    if (!auth.isAuthenticated()) return;
    this.mounted = true;
    const user = auth.getUser();
    this.role = (user?.role || 'STUDENT').toUpperCase();
    this.migrateLegacyKey();

    this.injectStyles();
    this.ensureSprite();
    this.renderDom();
    this.checkStatus();
  }

  migrateLegacyKey() {
    try {
      const legacy = sessionStorage.getItem(LEGACY_KEY_STORAGE);
      if (legacy && !localStorage.getItem(KEY_STORAGE)) {
        localStorage.setItem(KEY_STORAGE, legacy);
      }
      sessionStorage.removeItem(LEGACY_KEY_STORAGE);
    } catch { }
  }

  async ensureSprite() {
    if (document.getElementById('__svg_sprite_container__') || document.getElementById('sprite-container')?.querySelector('symbol')) return;
    try {
      sessionStorage.removeItem('pa_svg_sprite_v2');
      let svgText = sessionStorage.getItem('pa_svg_sprite_v3');
      if (!svgText || !svgText.includes('ph-buildings')) {
        const r = await fetch('/icons/sprite.svg?v=3');
        if (r.ok) {
          svgText = await r.text();
          try { sessionStorage.setItem('pa_svg_sprite_v3', svgText); } catch { }
        }
      }
      if (svgText && svgText.includes('<svg')) {
        const div = document.createElement('div');
        div.id = '__svg_sprite_container__';
        div.style.cssText = 'position:absolute;width:0;height:0;overflow:hidden;pointer-events:none;';
        div.innerHTML = svgText;
        document.body.insertBefore(div, document.body.firstChild);
      }
    } catch { }
  }

  injectStyles() {
    if (document.getElementById('pa-ai-widget-css')) return;
    const style = document.createElement('style');
    style.id = 'pa-ai-widget-css';
    style.textContent = `
      .pa-ai-fab, .pa-ai-drawer {
        --ai-bg: #FFFFFF;
        --ai-surface-2: #F1F5F9;
        --ai-surface-3: #CBD5E1;
        --ai-ink: #0F172A;
        --ai-ink-2: #334155;
        --ai-muted: #64748B;
        --ai-accent: #0E6B5C;
        --ai-accent-ink: #FFFFFF;
        --ai-accent-soft: #E6F4F1;
        --ai-accent-soft-ink: #0B5549;
        --ai-danger: #DC2626;
        --ai-success: #15803D;
        --ai-warning: #B45309;
        --ai-shadow: 0 20px 50px rgba(15, 23, 42, 0.24);
        font-family: inherit;
        box-sizing: border-box;
      }
      .pa-ai-drawer *, .pa-ai-drawer *::before, .pa-ai-drawer *::after {
        box-sizing: border-box;
      }
      html[data-domain="institute"] .pa-ai-fab,
      html[data-domain="institute"] .pa-ai-drawer {
        --ai-accent: #8C2433;
        --ai-accent-ink: #FFFFFF;
        --ai-accent-soft: #FCECEF;
        --ai-accent-soft-ink: #7A1C2A;
      }
      html[data-domain="portal"] .pa-ai-fab,
      html[data-domain="portal"] .pa-ai-drawer {
        --ai-accent: #855D12;
        --ai-accent-ink: #FFFFFF;
        --ai-accent-soft: #FEF5E7;
        --ai-accent-soft-ink: #704D0D;
      }
      html[data-theme="dark"] .pa-ai-fab,
      html[data-theme="dark"] .pa-ai-drawer,
      html[data-bs-theme="dark"] .pa-ai-fab,
      html[data-bs-theme="dark"] .pa-ai-drawer {
        --ai-bg: #22242A;
        --ai-surface-2: #191A1E;
        --ai-surface-3: #333842;
        --ai-ink: #F8FAFC;
        --ai-ink-2: #CBD5E1;
        --ai-muted: #94A3B8;
        --ai-accent: #0F766E;
        --ai-accent-ink: #FFFFFF;
        --ai-accent-soft: rgba(20, 184, 166, 0.16);
        --ai-accent-soft-ink: #5EEAD4;
        --ai-danger: #F87171;
        --ai-success: #4ADE80;
        --ai-warning: #FBBF24;
        --ai-shadow: 0 20px 55px rgba(0, 0, 0, 0.65);
      }
      html[data-theme="dark"][data-domain="institute"] .pa-ai-fab,
      html[data-theme="dark"][data-domain="institute"] .pa-ai-drawer {
        --ai-accent: #9F2D3E;
        --ai-accent-ink: #FFFFFF;
        --ai-accent-soft: rgba(244, 63, 94, 0.18);
        --ai-accent-soft-ink: #FDA4AF;
      }
      html[data-theme="dark"][data-domain="portal"] .pa-ai-fab,
      html[data-theme="dark"][data-domain="portal"] .pa-ai-drawer {
        --ai-accent: #9A6E17;
        --ai-accent-ink: #FFFFFF;
        --ai-accent-soft: rgba(224, 181, 82, 0.18);
        --ai-accent-soft-ink: #FCD34D;
      }
      .pa-ai-fab {
        position: fixed;
        bottom: 18px;
        left: 18px;
        z-index: 1050;
        display: inline-flex;
        align-items: center;
        gap: 8px;
        padding: 10px 16px;
        border-radius: 9999px;
        background: var(--ai-accent);
        color: var(--ai-accent-ink);
        border: 1px solid rgba(255, 255, 255, 0.16);
        box-shadow: 0 10px 26px rgba(0, 0, 0, 0.28);
        font-weight: 700;
        font-size: 13px;
        line-height: 1;
        cursor: pointer;
        transition: transform 0.18s ease, box-shadow 0.18s ease, filter 0.18s ease;
      }
      .pa-ai-fab:hover {
        transform: translateY(-2px);
        filter: brightness(1.06);
        box-shadow: 0 14px 30px rgba(0, 0, 0, 0.34);
      }
      .pa-ai-drawer {
        position: fixed;
        bottom: 74px;
        left: 18px;
        z-index: 1055;
        width: 390px;
        max-width: calc(100vw - 24px);
        max-height: min(600px, calc(100vh - 104px));
        background: var(--ai-bg);
        color: var(--ai-ink);
        border: 1px solid var(--ai-surface-3);
        border-radius: 16px;
        box-shadow: var(--ai-shadow);
        display: none;
        flex-direction: column;
        overflow: hidden;
      }
      .pa-ai-drawer.open { display: flex; }
      .pa-ai-header {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 8px;
        padding: 11px 14px;
        background: var(--ai-surface-2);
        border-bottom: 1px solid var(--ai-surface-3);
      }
      .pa-ai-title {
        font-weight: 700;
        font-size: 13px;
        line-height: 1.25;
        color: var(--ai-ink);
      }
      .pa-ai-subtitle {
        font-size: 10.5px;
        line-height: 1.3;
        color: var(--ai-muted);
      }
      .pa-ai-icon-btn {
        display: inline-flex;
        align-items: center;
        justify-content: center;
        width: 28px;
        height: 28px;
        border-radius: 8px;
        background: var(--ai-bg);
        color: var(--ai-ink-2);
        border: 1px solid var(--ai-surface-3);
        cursor: pointer;
        padding: 0;
        transition: border-color 0.15s ease, color 0.15s ease, background 0.15s ease;
      }
      .pa-ai-icon-btn:hover,
      .pa-ai-icon-btn.active {
        border-color: var(--ai-accent);
        color: var(--ai-accent-soft-ink);
        background: var(--ai-accent-soft);
      }
      .pa-ai-settings {
        display: none;
        padding: 11px 13px;
        background: var(--ai-surface-2);
        border-bottom: 1px solid var(--ai-surface-3);
        font-size: 11.5px;
        color: var(--ai-ink-2);
        gap: 9px;
        flex-direction: column;
      }
      .pa-ai-settings.open { display: flex; }
      .pa-ai-label {
        font-weight: 700;
        font-size: 11px;
        color: var(--ai-ink);
        margin-bottom: 4px;
        display: flex;
        justify-content: space-between;
        align-items: center;
        gap: 6px;
      }
      .pa-ai-input, .pa-ai-select {
        width: 100%;
        padding: 7px 10px;
        font-size: 12px;
        font-family: inherit;
        color: var(--ai-ink);
        background: var(--ai-bg);
        border: 1px solid var(--ai-surface-3);
        border-radius: 8px;
        outline: none;
      }
      .pa-ai-input:focus, .pa-ai-select:focus {
        border-color: var(--ai-accent);
      }
      .pa-ai-input::placeholder {
        color: var(--ai-muted);
        opacity: 0.9;
      }
      .pa-ai-btn {
        display: inline-flex;
        align-items: center;
        justify-content: center;
        gap: 5px;
        padding: 7px 11px;
        border-radius: 8px;
        font-size: 11.5px;
        font-weight: 600;
        font-family: inherit;
        cursor: pointer;
        white-space: nowrap;
        border: 1px solid transparent;
        transition: filter 0.15s ease, opacity 0.15s ease;
      }
      .pa-ai-btn:disabled { opacity: 0.6; cursor: not-allowed; }
      .pa-ai-btn-primary {
        background: var(--ai-accent);
        color: var(--ai-accent-ink);
      }
      .pa-ai-btn-primary:hover:not(:disabled) { filter: brightness(1.08); }
      .pa-ai-btn-outline {
        background: var(--ai-bg);
        color: var(--ai-ink-2);
        border-color: var(--ai-surface-3);
      }
      .pa-ai-btn-outline:hover:not(:disabled) {
        border-color: var(--ai-accent);
        color: var(--ai-ink);
      }
      .pa-ai-body {
        padding: 12px;
        overflow-y: auto;
        flex: 1 1 auto;
        display: flex;
        flex-direction: column;
        gap: 10px;
        min-height: 220px;
        background: var(--ai-bg);
      }
      .pa-ai-msg {
        padding: 9px 12px;
        border-radius: 12px;
        font-size: 12.5px;
        line-height: 1.5;
        max-width: 92%;
        word-break: break-word;
      }
      .pa-ai-msg.user {
        align-self: flex-end;
        background: var(--ai-accent);
        color: var(--ai-accent-ink);
        border-bottom-right-radius: 4px;
      }
      .pa-ai-msg.bot {
        align-self: flex-start;
        background: var(--ai-surface-2);
        color: var(--ai-ink);
        border: 1px solid var(--ai-surface-3);
        border-bottom-left-radius: 4px;
      }
      .pa-ai-msg code {
        font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
        font-size: 11px;
        padding: 1px 4px;
        border-radius: 4px;
        background: var(--ai-bg);
        border: 1px solid var(--ai-surface-3);
      }
      .pa-ai-notice {
        margin-top: 6px;
        padding: 5px 8px;
        border-radius: 7px;
        font-size: 10.5px;
        line-height: 1.35;
        background: var(--ai-bg);
        border: 1px solid var(--ai-surface-3);
        color: var(--ai-warning);
      }
      .pa-ai-match {
        display: block;
        margin-top: 7px;
        padding: 8px 10px;
        border-radius: 9px;
        border: 1px solid var(--ai-surface-3);
        background: var(--ai-bg);
        color: var(--ai-ink);
        text-decoration: none;
        transition: border-color 0.15s ease, transform 0.12s ease;
      }
      .pa-ai-match:hover {
        border-color: var(--ai-accent);
        transform: translateY(-1px);
      }
      .pa-ai-match-badge {
        font-size: 9.5px;
        padding: 2px 7px;
        border-radius: 999px;
        background: var(--ai-accent-soft);
        color: var(--ai-accent-soft-ink);
        font-weight: 700;
        flex-shrink: 0;
      }
      .pa-ai-chip {
        padding: 5px 10px;
        border-radius: 999px;
        border: 1px solid var(--ai-surface-3);
        background: var(--ai-bg);
        color: var(--ai-ink-2);
        font-size: 11px;
        font-family: inherit;
        cursor: pointer;
        transition: border-color 0.15s ease, color 0.15s ease, background 0.15s ease;
      }
      .pa-ai-chip:hover {
        border-color: var(--ai-accent);
        background: var(--ai-accent-soft);
        color: var(--ai-accent-soft-ink);
      }
      .pa-ai-footer {
        display: flex;
        gap: 6px;
        padding: 10px 12px;
        border-top: 1px solid var(--ai-surface-3);
        background: var(--ai-bg);
      }
      .pa-ai-dots {
        display: inline-flex;
        align-items: center;
        gap: 5px;
        color: var(--ai-muted);
        font-size: 12px;
      }
      .pa-ai-dot {
        width: 5px;
        height: 5px;
        border-radius: 50%;
        background: var(--ai-accent);
        animation: paAiPulse 1s infinite ease-in-out;
      }
      .pa-ai-dot:nth-child(2) { animation-delay: 0.16s; }
      .pa-ai-dot:nth-child(3) { animation-delay: 0.32s; }
      @keyframes paAiPulse {
        0%, 80%, 100% { opacity: 0.25; transform: scale(0.85); }
        40% { opacity: 1; transform: scale(1.1); }
      }
      @media (max-width: 640px) {
        .pa-ai-drawer { left: 10px; right: 10px; bottom: 70px; width: auto; max-height: 75vh; }
        .pa-ai-fab { bottom: 12px; left: 12px; padding: 9px 14px; font-size: 12px; }
      }
    `;
    document.head.appendChild(style);
  }

  getSuggestedPrompts() {
    if (this.role === 'STUDENT') {
      return ['Google questions', 'My resumes', 'Active drives', 'How to prepare for placements?'];
    }
    if (this.role === 'COMPANY') {
      return ['Active drives', 'Candidate pipeline', 'Question bank'];
    }
    return ['Search students', 'Pending resumes', 'Active drives', 'User IDs'];
  }

  welcomeMarkup() {
    const prompts = this.getSuggestedPrompts();
    return `
      <div class="pa-ai-msg bot">
        <div>Hi! I can search drives, company yearwise questions, resumes, notices, or guide you across pages allowed for <strong>${this.escape(this.role)}</strong>.</div>
        <div style="display:flex;flex-wrap:wrap;gap:6px;margin-top:8px;">
          ${prompts.map(p => `<button type="button" class="pa-ai-chip" data-q="${this.escape(p)}">${this.escape(p)}</button>`).join('')}
        </div>
      </div>
    `;
  }

  renderDom() {
    const fab = document.createElement('button');
    fab.type = 'button';
    fab.id = 'pa-ai-fab';
    fab.className = 'pa-ai-fab';
    fab.setAttribute('aria-label', 'Open Role-Scoped AI Search and Chatbot');
    fab.innerHTML = `${ICONS.sparkles}<span>AI Assistant</span>`;

    const drawer = document.createElement('section');
    drawer.id = 'pa-ai-drawer';
    drawer.className = 'pa-ai-drawer';
    drawer.setAttribute('aria-label', 'Role-Scoped AI Assistant');
    const storedKey = this.getStoredKey();
    const storedStyle = this.getResponseStyle();

    drawer.innerHTML = `
      <div class="pa-ai-header">
        <div style="display:flex;align-items:center;gap:8px;min-width:0;">
          <img src="/assets/brand/logo-emblem-gold.jpg" alt="Placement Secretariat" width="24" height="24" style="width:24px;height:24px;max-width:24px;max-height:24px;border-radius:6px;object-fit:cover;border:1px solid rgba(184,137,43,0.4);background:#fff;flex-shrink:0;">
          <div style="min-width:0;">
            <div class="pa-ai-title">Secretariat AI Finder</div>
            <div class="pa-ai-subtitle">Role: <strong>${this.escape(this.role)}</strong> <span id="pa-ai-key-status"></span></div>
          </div>
        </div>
        <div style="display:flex;align-items:center;gap:5px;flex-shrink:0;">
          <button type="button" id="pa-ai-clear-chat" class="pa-ai-icon-btn" title="Clear conversation" aria-label="Clear conversation">${ICONS.trash}</button>
          <button type="button" id="pa-ai-close" class="pa-ai-icon-btn" title="Close" aria-label="Close AI Assistant">${ICONS.close}</button>
        </div>
      </div>

      <div class="pa-ai-body" id="pa-ai-messages">${this.welcomeMarkup()}</div>

      <form class="pa-ai-footer" id="pa-ai-form">
        <input type="text" id="pa-ai-input" class="pa-ai-input" placeholder="Ask or search anything for ${this.escape(this.role)}..." autocomplete="off">
        <button type="submit" id="pa-ai-send-btn" class="pa-ai-btn pa-ai-btn-primary" aria-label="Send query">${ICONS.send}</button>
      </form>
    `;

    document.body.appendChild(fab);
    document.body.appendChild(drawer);

    fab.addEventListener('click', () => this.toggle());
    drawer.querySelector('#pa-ai-close').addEventListener('click', () => this.toggle(false));
    drawer.querySelector('#pa-ai-clear-chat').addEventListener('click', () => this.resetChat());

    this.bindWelcomeChips();

    drawer.querySelector('#pa-ai-form').addEventListener('submit', (e) => {
      e.preventDefault();
      if (this.isBusy) return;
      const inp = drawer.querySelector('#pa-ai-input');
      const txt = inp.value.trim();
      if (!txt) return;
      inp.value = '';
      this.ask(txt);
    });
  }

  bindWelcomeChips() {
    document.querySelectorAll('#pa-ai-messages .pa-ai-chip').forEach(ch => {
      ch.addEventListener('click', () => {
        if (!this.isBusy) this.ask(ch.dataset.q);
      });
    });
  }

  resetChat() {
    this.history = [];
    const box = document.getElementById('pa-ai-messages');
    if (!box) return;
    box.innerHTML = this.welcomeMarkup();
    this.bindWelcomeChips();
  }

  toggle(forceState) {
    const drawer = document.getElementById('pa-ai-drawer');
    if (!drawer) return;
    this.isOpen = typeof forceState === 'boolean' ? forceState : !this.isOpen;
    drawer.classList.toggle('open', this.isOpen);
    if (this.isOpen) {
      setTimeout(() => document.getElementById('pa-ai-input')?.focus(), 50);
    }
  }

  getStoredKey() {
    try { return localStorage.getItem(KEY_STORAGE) || ''; } catch { return ''; }
  }

  getResponseStyle() {
    try {
      return localStorage.getItem(STYLE_STORAGE) === 'detailed' ? 'detailed' : 'concise';
    } catch {
      return 'concise';
    }
  }

  async verifyAndSaveKey() {
    const input = document.getElementById('pa-ai-key-input');
    const feedback = document.getElementById('pa-ai-key-feedback');
    const btn = document.getElementById('pa-ai-key-save');
    const val = (input?.value || '').trim();

    if (!val) {
      this.clearKey();
      return;
    }

    btn.disabled = true;
    feedback.style.color = 'var(--ai-muted)';
    feedback.textContent = 'Checking key with Gemini API...';

    try {
      localStorage.setItem(KEY_STORAGE, val);
    } catch { }
    this.updateKeyBadge();

    try {
      const token = auth.getToken();
      const headers = { 'X-Gemini-Api-Key': val };
      if (token) headers['Authorization'] = `Bearer ${token}`;

      const res = await fetch('/api/assistant/verify-key', { method: 'POST', headers });
      const json = await res.json().catch(() => ({}));
      const data = json?.data || {};

      if (res.ok && data.valid) {
        if (data.model) this.modelName = data.model;
        feedback.style.color = 'var(--ai-success)';
        feedback.textContent = `Key verified and saved (${this.modelName}).`;
        const info = document.getElementById('pa-ai-model-info');
        if (info) {
          info.innerHTML = `Model: <strong>${this.escape(this.modelName)}</strong> &middot; Verified custom key active.`;
        }
      } else {
        feedback.style.color = 'var(--ai-warning)';
        feedback.textContent = `Saved locally, but check failed: ${data.message || `HTTP ${res.status}`}`;
      }
    } catch (err) {
      feedback.style.color = 'var(--ai-warning)';
      feedback.textContent = `Saved locally; verification could not reach server (${err.message}).`;
    } finally {
      btn.disabled = false;
      this.updateKeyBadge();
    }
  }

  clearKey() {
    try {
      localStorage.removeItem(KEY_STORAGE);
      sessionStorage.removeItem(LEGACY_KEY_STORAGE);
    } catch { }
    const input = document.getElementById('pa-ai-key-input');
    const feedback = document.getElementById('pa-ai-key-feedback');
    if (input) input.value = '';
    if (feedback) {
      feedback.style.color = 'var(--ai-muted)';
      feedback.textContent = 'Custom key removed.';
    }
    this.updateKeyBadge();
  }

  async checkStatus() {
    try {
      const token = auth.getToken();
      const res = await fetch('/api/assistant/status', {
        headers: token ? { Authorization: `Bearer ${token}` } : {}
      });
      if (res.ok) {
        const json = await res.json();
        const data = json?.data || {};
        this.serverKeyConfigured = Boolean(data.serverKeyConfigured);
        if (data.role) this.role = data.role;
        if (data.model) this.modelName = data.model;
        const info = document.getElementById('pa-ai-model-info');
        if (info) {
          info.innerHTML = `Model: <strong>${this.escape(this.modelName)}</strong> &middot; Key stays in localStorage and only calls /api/assistant.`;
        }
      }
    } catch { }
    this.updateKeyBadge();
  }

  updateKeyBadge() {
    const el = document.getElementById('pa-ai-key-status');
    if (!el) return;
    if (this.getStoredKey()) {
      el.textContent = '• Custom Key';
      el.style.color = 'var(--ai-success)';
    } else if (this.serverKeyConfigured) {
      el.textContent = '• Gemini Active';
      el.style.color = 'var(--ai-success)';
    } else {
      el.textContent = '• Role Search';
      el.style.color = 'var(--ai-muted)';
    }
  }

  async ask(query) {
    const container = document.getElementById('pa-ai-messages');
    const sendBtn = document.getElementById('pa-ai-send-btn');
    this.isBusy = true;
    if (sendBtn) sendBtn.disabled = true;

    const userMsg = document.createElement('div');
    userMsg.className = 'pa-ai-msg user';
    userMsg.textContent = query;
    container.appendChild(userMsg);

    const botMsg = document.createElement('div');
    botMsg.className = 'pa-ai-msg bot';
    botMsg.innerHTML = `
      <div class="pa-ai-dots">
        <span class="pa-ai-dot"></span>
        <span class="pa-ai-dot"></span>
        <span class="pa-ai-dot"></span>
        <span>Searching role-permitted data...</span>
      </div>
    `;
    container.appendChild(botMsg);
    container.scrollTop = container.scrollHeight;

    try {
      const token = auth.getToken();
      const customKey = this.getStoredKey();
      const headers = { 'Content-Type': 'application/json' };
      if (token) headers['Authorization'] = `Bearer ${token}`;
      if (customKey) headers['X-Gemini-Api-Key'] = customKey;

      const resp = await fetch('/api/assistant/chat', {
        method: 'POST',
        headers,
        body: JSON.stringify({
          message: query,
          responseStyle: this.getResponseStyle(),
          history: this.history.slice(-6)
        })
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const json = await resp.json();
      const data = json?.data || {};
      const matches = Array.isArray(data.matches) ? data.matches : [];
      const replyText = data.reply || 'Here are your role-filtered results:';

      this.history.push({ role: 'user', text: query });
      this.history.push({ role: 'model', text: replyText });
      if (this.history.length > 12) this.history = this.history.slice(-12);

      const fallbackNotice = data.fallbackReason
        ? `<div class="pa-ai-notice">${this.escape(data.fallbackReason)}</div>`
        : '';

      botMsg.innerHTML = `
        <div>${this.formatReply(replyText)}</div>
        ${fallbackNotice}
        ${matches.length ? matches.map(m => `
          <a class="pa-ai-match" href="${this.escape(m.url)}">
            <div style="display:flex;justify-content:space-between;align-items:center;gap:6px;">
              <strong style="font-size:12px;">${this.escape(m.title)}</strong>
              <span class="pa-ai-match-badge">${this.escape(m.type)}</span>
            </div>
            <div style="font-size:11px;color:var(--ai-muted);margin-top:2px;">${this.escape(m.subtitle || '')}</div>
          </a>
        `).join('') : ''}
      `;
    } catch (err) {
      botMsg.innerHTML = `<span style="color:var(--ai-danger);">Could not query assistant (${this.escape(err.message)}).</span>`;
    } finally {
      this.isBusy = false;
      if (sendBtn) sendBtn.disabled = false;
      container.scrollTop = container.scrollHeight;
    }
  }

  formatReply(text) {
    const safe = this.escape(text || '');
    return safe
      .replace(/\[([^\]]+)\]\([^)]*\)/g, '<strong>$1</strong>')
      .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
      .replace(/`([^`]+)`/g, '<code>$1</code>')
      .replace(/(^|\n)[*-]\s+/g, '$1&bull; ')
      .replace(/\n/g, '<br>');
  }

  escape(s) {
    return String(s || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }
}

const aiAssistant = new AiAssistantWidget();
export default aiAssistant;
