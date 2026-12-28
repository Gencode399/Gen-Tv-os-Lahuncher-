// The room a Nuvio plugin runs in. Everything a plugin may expect from a browser or from Nuvio is
// built here on top of four functions from native/cpp/script.cpp: __send, __load, __finish, __chance.
(function (g) {
  'use strict';
  g.global = g.window = g.self = g;

  // Messages -------------------------------------------------------------------------------------
  var waiting = new Map(), last = 0;
  function ask(kind, body, done) {
    var id = ++last;
    waiting.set(id, done);
    __send(JSON.stringify(Object.assign({ id: id, kind: kind }, body)));
    return id;
  }
  g.__deliver = function (text) {
    var m = JSON.parse(text), done = waiting.get(m.id);
    if (!done) return;
    if (!m.more) waiting.delete(m.id);
    done(m);
  };

  function show(v) {
    if (typeof v === 'string') return v;
    if (v instanceof Error) return v.name + ': ' + v.message;
    try { return JSON.stringify(v) || String(v); } catch (e) { return String(v); }
  }
  g.console = {};
  ['log', 'info', 'warn', 'error', 'debug', 'trace'].forEach(function (level) {
    g.console[level] = function () {
      __send(JSON.stringify({ kind: 'log', level: level, text: Array.prototype.map.call(arguments, show).join(' ').slice(0, 2000) }));
    };
  });

  // Time -----------------------------------------------------------------------------------------
  var repeating = new Set();
  g.setTimeout = function (f, ms) {
    var rest = Array.prototype.slice.call(arguments, 2);
    return ask('timer', { ms: Math.max(0, +ms || 0) }, function () { if (typeof f === 'function') f.apply(null, rest); });
  };
  g.clearTimeout = g.clearInterval = function (id) {
    repeating.delete(id);
    if (waiting.delete(id)) __send(JSON.stringify({ id: id, kind: 'forget' }));
  };
  g.setInterval = function (f, ms) {
    var first = null;
    function again() {
      var id = ask('timer', { ms: Math.max(10, +ms || 0) }, function () {
        if (!repeating.has(first)) return;
        f();
        if (repeating.has(first)) again();
      });
      if (first === null) { first = id; repeating.add(id); }
    }
    again();
    return first;
  };
  g.setImmediate = function (f) { return g.setTimeout(f, 0); };
  g.queueMicrotask = g.queueMicrotask || function (f) { Promise.resolve().then(f); };

  // Bytes and text ---------------------------------------------------------------------------------
  var B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  function toBase64(bytes) {
    var out = '';
    for (var i = 0; i < bytes.length; i += 3) {
      var n = bytes[i] << 16 | (bytes[i + 1] || 0) << 8 | (bytes[i + 2] || 0);
      out += B64[n >> 18] + B64[n >> 12 & 63] + (i + 1 < bytes.length ? B64[n >> 6 & 63] : '=') + (i + 2 < bytes.length ? B64[n & 63] : '=');
    }
    return out;
  }
  function fromBase64(text) {
    var s = String(text).replace(/[\s=]+/g, '').replace(/-/g, '+').replace(/_/g, '/');
    var out = new Uint8Array(Math.floor(s.length * 3 / 4)), n = 0, bits = 0, at = 0;
    for (var i = 0; i < s.length; i++) {
      var v = B64.indexOf(s[i]);
      if (v < 0) throw new Error('InvalidCharacterError');
      n = (n << 6 | v) & 0xffffff;
      bits += 6;
      if (bits >= 8) { bits -= 8; out[at++] = n >> bits & 255; }
    }
    return out.subarray(0, at);
  }
  g.atob = function (s) {
    var b = fromBase64(s), out = '';
    for (var i = 0; i < b.length; i++) out += String.fromCharCode(b[i]);
    return out;
  };
  g.btoa = function (s) {
    s = String(s);
    var b = new Uint8Array(s.length);
    for (var i = 0; i < s.length; i++) {
      if (s.charCodeAt(i) > 255) throw new Error('InvalidCharacterError');
      b[i] = s.charCodeAt(i);
    }
    return toBase64(b);
  };
  g.TextEncoder = function () { this.encoding = 'utf-8'; };
  g.TextEncoder.prototype.encode = function (s) {
    var e = unescape(encodeURIComponent(String(s === undefined ? '' : s).replace(/[\ud800-\udbff](?![\udc00-\udfff])|(^|[^\ud800-\udbff])[\udc00-\udfff]/g, '$1\ufffd')));
    var b = new Uint8Array(e.length);
    for (var i = 0; i < e.length; i++) b[i] = e.charCodeAt(i);
    return b;
  };
  g.TextDecoder = function (label) { this.encoding = String(label || 'utf-8').toLowerCase(); };
  g.TextDecoder.prototype.decode = function (v) {
    if (!v) return '';
    var b = view(v), out = [], i = 0;
    if (/^(latin1|iso-8859-1|windows-1252|ascii|us-ascii)$/.test(this.encoding)) {
      for (; i < b.length; i++) out.push(String.fromCharCode(b[i]));
      return out.join('');
    }
    while (i < b.length) {
      var c = b[i++], more = c < 128 ? 0 : c >= 0xc2 && c < 0xe0 ? 1 : c >= 0xe0 && c < 0xf0 ? 2 : c >= 0xf0 && c < 0xf5 ? 3 : -1;
      var p = more === 0 ? c : more === 1 ? c & 31 : more === 2 ? c & 15 : c & 7;
      for (var k = 0; k < more; k++) {
        if ((b[i] & 0xc0) !== 0x80) { more = -1; break; }
        p = p << 6 | b[i++] & 63;
      }
      out.push(more < 0 || p > 0x10ffff ? '\ufffd' : String.fromCodePoint(p));
    }
    return out.join('').replace(/^\ufeff/, '');
  };
  function view(v) {
    return v instanceof Uint8Array ? v : ArrayBuffer.isView(v) ? new Uint8Array(v.buffer, v.byteOffset, v.byteLength) : new Uint8Array(v);
  }
  g.crypto = {
    getRandomValues: function (a) {
      var b = new Uint8Array(a.buffer, a.byteOffset, a.byteLength);
      for (var i = 0; i < b.length; i++) b[i] = __chance() & 255;
      return a;
    },
    randomUUID: function () {
      var b = g.crypto.getRandomValues(new Uint8Array(16));
      b[6] = b[6] & 15 | 64;
      b[8] = b[8] & 63 | 128;
      return Array.from(b, function (v, i) { return (i === 4 || i === 6 || i === 8 || i === 10 ? '-' : '') + (v + 256).toString(16).slice(1); }).join('');
    },
  };

  // Addresses ----------------------------------------------------------------------------------------
  function plus(s) {
    s = s.replace(/\+/g, ' ');
    try { return decodeURIComponent(s); } catch (e) { return s; }
  }
  function encode(s) { return encodeURIComponent(s).replace(/%20/g, '+').replace(/[!'()~]/g, function (c) { return '%' + c.charCodeAt(0).toString(16).toUpperCase(); }); }
  var URLSearchParams = g.URLSearchParams = function (init) {
    var list = this._list = [];
    if (init === undefined || init === null) return;
    if (init instanceof URLSearchParams) init._list.forEach(function (p) { list.push(p.slice()); });
    else if (typeof init === 'object' && typeof init[Symbol.iterator] === 'function') Array.from(init, function (p) { list.push([String(p[0]), String(p[1])]); });
    else if (typeof init === 'object') Object.keys(init).forEach(function (k) { list.push([k, String(init[k])]); });
    else String(init).replace(/^\?/, '').split('&').forEach(function (p) {
      if (!p) return;
      var at = p.indexOf('=');
      list.push(at < 0 ? [plus(p), ''] : [plus(p.slice(0, at)), plus(p.slice(at + 1))]);
    });
  };
  URLSearchParams.prototype = {
    constructor: URLSearchParams,
    _changed: function () { if (this._url) { var s = this.toString(); this._url.search = s ? '?' + s : ''; } },
    get: function (k) { var p = this._list.find(function (p) { return p[0] === String(k); }); return p ? p[1] : null; },
    getAll: function (k) { return this._list.filter(function (p) { return p[0] === String(k); }).map(function (p) { return p[1]; }); },
    has: function (k) { return this.get(k) !== null; },
    append: function (k, v) { this._list.push([String(k), String(v)]); this._changed(); },
    'delete': function (k) { this._list = this._list.filter(function (p) { return p[0] !== String(k); }); this._changed(); },
    set: function (k, v) {
      var p = this._list.find(function (p) { return p[0] === String(k); });
      if (!p) return this.append(k, v);
      p[1] = String(v);
      this._list = this._list.filter(function (q) { return q === p || q[0] !== p[0]; });
      this._changed();
    },
    sort: function () { this._list.sort(function (a, b) { return a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0; }); this._changed(); },
    forEach: function (f, self) { this._list.slice().forEach(function (p) { f.call(self, p[1], p[0], this); }, this); },
    keys: function () { return this._list.map(function (p) { return p[0]; })[Symbol.iterator](); },
    values: function () { return this._list.map(function (p) { return p[1]; })[Symbol.iterator](); },
    entries: function () { return this._list.map(function (p) { return p.slice(); })[Symbol.iterator](); },
    toString: function () { return this._list.map(function (p) { return encode(p[0]) + '=' + encode(p[1]); }).join('&'); },
  };
  URLSearchParams.prototype[Symbol.iterator] = URLSearchParams.prototype.entries;
  Object.defineProperty(URLSearchParams.prototype, 'size', { get: function () { return this._list.length; } });

  function tidy(path) {
    var out = [], parts = path.split('/');
    parts.forEach(function (p, i) {
      var end = i === parts.length - 1;
      if (p === '..') { if (out.length > 1) out.pop(); if (end) out.push(''); }
      else if (p === '.') { if (end) out.push(''); }
      else out.push(p);
    });
    return out.join('/') || '/';
  }
  var PORTS = { 'http:': '80', 'https:': '443', 'ws:': '80', 'wss:': '443' };
  var URL = g.URL = function (text, base) {
    text = String(text).trim();
    var m = /^([a-z][a-z0-9+.-]*:)(.*)$/i.exec(text);
    if (!m) {
      if (base === undefined) throw new TypeError('Invalid URL: ' + text);
      var b = base instanceof URL ? base : new URL(base);
      if (text.slice(0, 2) === '//') text = b.protocol + text;
      else if (text[0] === '/') text = b.origin + text;
      else if (text[0] === '?') text = b.origin + b.pathname + text;
      else if (text[0] === '#' || text === '') text = b.origin + b.pathname + b.search + text;
      else text = b.origin + b.pathname.replace(/[^\/]*$/, '') + text;
      m = /^([a-z][a-z0-9+.-]*:)(.*)$/i.exec(text);
    }
    this.protocol = m[1].toLowerCase();
    var rest = m[2], at = rest.indexOf('#');
    this.hash = at < 0 ? '' : rest.slice(at);
    if (at >= 0) rest = rest.slice(0, at);
    at = rest.indexOf('?');
    this.search = at < 0 ? '' : rest.slice(at).replace(/ /g, '%20');
    if (at >= 0) rest = rest.slice(0, at);
    this.username = this.password = this.port = this.hostname = '';
    if (rest.slice(0, 2) === '//') {
      var a = /^\/\/(?:([^@\/]*)@)?(\[[^\]]*\]|[^:\/]*)(?::(\d*))?(.*)$/.exec(rest);
      if (!a || !a[2] && this.protocol !== 'file:') throw new TypeError('Invalid URL: ' + text);
      if (a[1]) { this.username = a[1].split(':')[0]; this.password = a[1].split(':').slice(1).join(':'); }
      this.hostname = a[2].toLowerCase();
      this.port = a[3] && a[3] !== PORTS[this.protocol] ? a[3] : '';
      this.pathname = tidy(a[4].replace(/ /g, '%20') || '/');
    } else this.pathname = rest;
    this.searchParams = new URLSearchParams(this.search);
    this.searchParams._url = this;
  };
  Object.defineProperties(URL.prototype, {
    host: { get: function () { return this.hostname + (this.port ? ':' + this.port : ''); }, set: function (v) { var p = String(v).split(':'); this.hostname = p[0]; this.port = p[1] || ''; } },
    origin: { get: function () { return PORTS[this.protocol] ? this.protocol + '//' + this.host : 'null'; } },
    href: {
      get: function () {
        var user = this.username ? this.username + (this.password ? ':' + this.password : '') + '@' : '';
        return this.protocol + (this.hostname || this.protocol === 'file:' ? '//' + user + this.host : '') + this.pathname + (this.search === '?' ? '' : this.search) + this.hash;
      },
      set: function (v) { URL.call(this, v); },
    },
  });
  URL.prototype.toString = URL.prototype.toJSON = function () { return this.href; };
  URL.canParse = function (u, b) { try { new URL(u, b); return true; } catch (e) { return false; } };

  // Network --------------------------------------------------------------------------------------------
  var AbortSignal = g.AbortSignal = function () { this.aborted = false; this.reason = undefined; this.onabort = null; this._heard = []; };
  AbortSignal.prototype = {
    constructor: AbortSignal,
    addEventListener: function (t, f) { if (t === 'abort' && typeof f === 'function') this._heard.push(f); },
    removeEventListener: function (t, f) { this._heard = this._heard.filter(function (h) { return h !== f; }); },
    throwIfAborted: function () { if (this.aborted) throw this.reason; },
  };
  function abort(signal, reason) {
    if (signal.aborted) return;
    signal.aborted = true;
    signal.reason = reason === undefined ? named('AbortError', 'The operation was aborted.') : reason;
    var e = { type: 'abort', target: signal };
    if (typeof signal.onabort === 'function') signal.onabort(e);
    signal._heard.slice().forEach(function (f) { f.call(signal, e); });
  }
  function named(name, message) { var e = new Error(message); e.name = name; return e; }
  g.DOMException = function (message, name) { return named(name || 'Error', message); };
  g.AbortController = function () { this.signal = new AbortSignal(); };
  g.AbortController.prototype.abort = function (r) { abort(this.signal, r); };
  AbortSignal.timeout = function (ms) { var s = new AbortSignal(); g.setTimeout(function () { abort(s, named('TimeoutError', 'The operation timed out.')); }, ms); return s; };
  AbortSignal.abort = function (r) { var s = new AbortSignal(); abort(s, r); return s; };
  AbortSignal.any = function (list) { var s = new AbortSignal(); list.forEach(function (o) { if (o.aborted) abort(s, o.reason); else o.addEventListener('abort', function () { abort(s, o.reason); }); }); return s; };

  var Headers = g.Headers = function (init) {
    this._map = new Map();
    var self = this;
    if (!init) return;
    if (init instanceof Headers) init.forEach(function (v, k) { self.append(k, v); });
    else if (typeof init[Symbol.iterator] === 'function') Array.from(init, function (p) { self.append(p[0], p[1]); });
    else Object.keys(init).forEach(function (k) { if (init[k] !== undefined && init[k] !== null) self.append(k, init[k]); });
  };
  Headers.prototype = {
    constructor: Headers,
    get: function (k) { var v = this._map.get(String(k).toLowerCase()); return v === undefined ? null : v; },
    has: function (k) { return this._map.has(String(k).toLowerCase()); },
    set: function (k, v) { this._map.set(String(k).toLowerCase(), String(v)); },
    append: function (k, v) { var o = this.get(k); this.set(k, o === null ? v : o + ', ' + v); },
    'delete': function (k) { this._map.delete(String(k).toLowerCase()); },
    forEach: function (f, self) { this._map.forEach(function (v, k) { f.call(self, v, k, this); }, this); },
    keys: function () { return this._map.keys(); },
    values: function () { return this._map.values(); },
    entries: function () { return this._map.entries(); },
    getSetCookie: function () { return this._cookies || []; },
    raw: function () { var o = {}; this.forEach(function (v, k) { o[k] = [v]; }); if (this._cookies) o['set-cookie'] = this._cookies; return o; },
    toJSON: function () { return Object.fromEntries(this._map); },
  };
  Headers.prototype[Symbol.iterator] = Headers.prototype.entries;

  var FormData = g.FormData = function () { this._list = []; };
  FormData.prototype = Object.create(URLSearchParams.prototype);
  FormData.prototype.constructor = FormData;

  function Body(m) { this._text = m.text; this._b64 = m.b64; this.bodyUsed = false; }
  var Response = g.Response = function (m, init) {
    if (!m || m.id === undefined) m = { text: m === undefined || m === null ? '' : String(m), status: (init || {}).status || 200, statusText: (init || {}).statusText || '', headers: [], url: '' };
    Body.call(this, m);
    this.status = m.status;
    this.statusText = m.statusText || '';
    this.ok = m.status >= 200 && m.status < 300;
    this.url = m.url;
    this.redirected = !!m.moved;
    this.type = 'basic';
    this.headers = new Headers(init && init.headers || m.headers);
    this.headers._cookies = (m.headers || []).filter(function (h) { return h[0].toLowerCase() === 'set-cookie'; }).map(function (h) { return h[1]; });
    this._m = m;
  };
  Response.prototype = {
    constructor: Response,
    text: function () { return Promise.resolve(this._b64 !== undefined ? new TextDecoder().decode(fromBase64(this._b64)) : this._text); },
    json: function () { return this.text().then(function (t) { return JSON.parse(t); }); },
    bytes: function () { return Promise.resolve(this._b64 !== undefined ? fromBase64(this._b64).slice() : new TextEncoder().encode(this._text)); },
    arrayBuffer: function () { return this.bytes().then(function (b) { return b.buffer; }); },
    clone: function () { return new Response(this._m); },
  };
  g.Request = function (url, o) { Object.assign(this, o); this.url = String(url && url.url || url); };

  g.fetch = function (url, o) {
    if (url instanceof g.Request) { o = Object.assign({}, url, o); url = url.url; }
    o = o || {};
    return new Promise(function (resolve, reject) {
      var signal = o.signal, headers = new Headers(o.headers), body = o.body, send = {};
      if (signal && signal.aborted) return reject(signal.reason);
      if (body !== undefined && body !== null) {
        if (typeof body === 'object' && (body instanceof ArrayBuffer || ArrayBuffer.isView(body))) send.b64 = toBase64(view(body));
        else {
          send.body = String(body);
          if (body instanceof URLSearchParams && !headers.has('content-type')) headers.set('content-type', 'application/x-www-form-urlencoded;charset=UTF-8');
        }
      }
      var id = ask('fetch', Object.assign(send, {
        url: String(url), method: String(o.method || 'GET').toUpperCase(), headers: Array.from(headers), follow: o.redirect !== 'manual' && o.redirect !== 'error',
      }), function (m) {
        if (m.error) reject(new TypeError('Network request failed: ' + m.error));
        else resolve(new Response(m));
      });
      if (signal && signal.addEventListener) signal.addEventListener('abort', function () {
        if (!waiting.delete(id)) return;
        __send(JSON.stringify({ id: id, kind: 'forget' }));
        reject(signal.reason);
      });
    });
  };

  // Libraries ---------------------------------------------------------------------------------------------
  function client(defaults) {
    function request(a, b) {
      var c = Object.assign({}, defaults, typeof a === 'string' ? Object.assign({ url: a }, b) : a);
      c.headers = Object.assign({}, defaults.headers, (typeof a === 'string' ? b : a || {})?.headers);
      var url = c.baseURL && !/^[a-z]+:/i.test(c.url || '') ? c.baseURL.replace(/\/$/, '') + '/' + String(c.url || '').replace(/^\//, '') : c.url;
      if (c.params) { var q = new URLSearchParams(c.params).toString(); if (q) url += (url.indexOf('?') < 0 ? '?' : '&') + q; }
      var body = c.data;
      if (body && typeof body === 'object' && !(body instanceof URLSearchParams) && !ArrayBuffer.isView(body) && !(body instanceof ArrayBuffer)) {
        body = JSON.stringify(body);
        if (!new Headers(c.headers).has('content-type')) c.headers['Content-Type'] = 'application/json';
      }
      var o = { method: c.method || 'GET', headers: c.headers, body: body, signal: c.signal, redirect: c.maxRedirects === 0 ? 'manual' : 'follow' };
      if (c.timeout) o.signal = c.signal ? AbortSignal.any([c.signal, AbortSignal.timeout(c.timeout)]) : AbortSignal.timeout(c.timeout);
      return g.fetch(url, o).then(function (r) {
        return (c.responseType === 'arraybuffer' ? r.arrayBuffer() : r.text()).then(function (d) {
          if (typeof d === 'string' && c.responseType !== 'text') { try { d = JSON.parse(d); } catch (e) { /* plain text */ } }
          var headers = r.headers.toJSON();
          if (r.headers.getSetCookie().length) headers['set-cookie'] = r.headers.getSetCookie();
          var out = { data: d, status: r.status, statusText: r.statusText, headers: headers, config: c, request: { responseURL: r.url, res: { responseUrl: r.url } } };
          if ((c.validateStatus || function (s) { return s >= 200 && s < 300; })(r.status)) return out;
          var e = new Error('Request failed with status code ' + r.status);
          e.response = out;
          e.isAxiosError = true;
          throw e;
        });
      });
    }
    request.request = request;
    request.defaults = defaults;
    ['get', 'delete', 'head', 'options'].forEach(function (m) { request[m] = function (u, c) { return request(Object.assign({}, c, { url: u, method: m })); }; });
    ['post', 'put', 'patch'].forEach(function (m) { request[m] = function (u, d, c) { return request(Object.assign({}, c, { url: u, data: d, method: m })); }; });
    request.create = function (d) { return client(Object.assign({}, defaults, d)); };
    request.isAxiosError = function (e) { return !!(e && e.isAxiosError); };
    request['default'] = request;
    return request;
  }

  var loaded = {}, ALIAS = {
    'cheerio-without-node-native': 'cheerio', 'react-native-cheerio': 'cheerio', 'cheerio-without-node': 'cheerio', 'cheerio/slim': 'cheerio', 'node-fetch': 'fetch', 'cross-fetch': 'fetch',
  };
  function run(source, name) {
    var module = { exports: {} };
    new Function('module', 'exports', 'require', source + '\n//# sourceURL=' + name)(module, module.exports, require);
    return module.exports;
  }
  function require(name) {
    name = String(name).replace(/^node:/, '');
    name = ALIAS[name] || name;
    if (/^crypto-js(\/|$)/.test(name)) {
      var all = loaded['crypto-js'] || (loaded['crypto-js'] = run(__load('crypto-js'), 'crypto-js'));
      var part = name.split('/')[1];
      if (!part || part === 'index' || part === 'crypto-js') return all;
      var short = Object.keys(all).concat(Object.keys(all.enc).map(function (k) { return 'enc.' + k; })).find(function (k) { return k.toLowerCase().replace('.', '-') === part.toLowerCase(); });
      return short ? (short.indexOf('enc.') === 0 ? all.enc[short.slice(4)] : all[short]) : all;
    }
    if (loaded[name]) return loaded[name];
    if (name === 'fetch') return loaded[name] = Object.assign(function () { return g.fetch.apply(null, arguments); }, { 'default': g.fetch, fetch: g.fetch, Headers: Headers, Response: Response });
    if (name === 'axios') return loaded[name] = client({ headers: {} });
    if (name === 'url') return { URL: URL, URLSearchParams: URLSearchParams };
    if (name === 'util') return { TextEncoder: g.TextEncoder, TextDecoder: g.TextDecoder };
    var source = __load(name);
    if (source === null) throw new Error("Module '" + name + "' is not available");
    return loaded[name] = run(source, name);
  }
  g.require = require;
  ['CryptoJS', 'cheerio', 'axios'].forEach(function (n) {
    Object.defineProperty(g, n, { configurable: true, get: function () { return require(n === 'CryptoJS' ? 'crypto-js' : n); }, set: function (v) { Object.defineProperty(g, n, { value: v, writable: true, configurable: true }); } });
  });

  // Start ------------------------------------------------------------------------------------------------------
  g.__start = function (code, args) {
    var a = JSON.parse(args);
    g.SCRAPER_ID = a.scraper;
    g.SCRAPER_SETTINGS = a.settings || {};
    g.TMDB_API_KEY = a.tmdbKey || '';
    g.process = { env: {}, version: 'v18.0.0', platform: 'android', nextTick: function (f) { g.queueMicrotask(f); } };
    var out = run(code, a.scraper + '.js');
    var get = out && (out.getStreams || out['default'] && (out['default'].getStreams || out['default'])) || g.getStreams;
    if (typeof get !== 'function') return __finish('[]', 'getStreams is missing');
    Promise.resolve().then(function () { return get(a.tmdbId, a.type, a.season === undefined ? null : a.season, a.episode === undefined ? null : a.episode); }).then(function (r) {
      __finish(JSON.stringify(Array.isArray(r) ? r : r && Array.isArray(r.streams) ? r.streams : []));
    }, function (e) {
      __finish('[]', show(e) + (e && e.stack ? '\n' + e.stack : ''));
    });
  };
})(globalThis);
