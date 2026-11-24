/* #bundle-source-hash: 570d4b321a5689f4d8112570961078ca1b30b407 */
const z = globalThis.LingXi && globalThis.LingXi.vue;
if (!z) throw new Error("插件需要宿主 Vue 运行时：globalThis.LingXi.vue 不可用");
z.BaseTransition;
z.BaseTransitionPropsValidators;
z.Comment;
z.DeprecationTypes;
z.EffectScope;
z.ErrorCodes;
z.ErrorTypeStrings;
const le = z.Fragment;
z.KeepAlive;
z.ReactiveEffect;
z.Static;
z.Suspense;
const gd = z.Teleport;
z.Text;
z.TrackOpTypes;
z.Transition;
z.TransitionGroup;
z.TriggerOpTypes;
z.VueElement;
z.__esModule;
z.assertNumber;
z.callWithAsyncErrorHandling;
z.callWithErrorHandling;
z.camelize;
z.capitalize;
z.cloneVNode;
z.compatUtils;
z.compile;
const Ft = z.computed;
z.createApp;
const br = z.createBlock, bt = z.createCommentVNode, lt = z.createElementBlock, P = z.createElementVNode;
z.createHydrationRenderer;
z.createPropsRestProxy;
z.createRenderer;
z.createSSRApp;
z.createSlots;
z.createStaticVNode;
const xo = z.createTextVNode, Ia = z.createVNode;
z.customRef;
z.defineAsyncComponent;
const Qe = z.defineComponent;
z.defineCustomElement;
z.defineEmits;
z.defineExpose;
z.defineModel;
z.defineOptions;
z.defineProps;
z.defineSSRCustomElement;
z.defineSlots;
z.devtools;
z.effect;
z.effectScope;
z.getCurrentInstance;
z.getCurrentScope;
z.getCurrentWatcher;
z.getTransitionRawChildren;
z.guardReactiveProps;
z.h;
z.handleError;
z.hasInjectionContext;
z.hydrate;
z.hydrateOnIdle;
z.hydrateOnInteraction;
z.hydrateOnMediaQuery;
z.hydrateOnVisible;
z.initCustomFormatter;
z.initDirectivesForSSR;
z.inject;
z.isMemoSame;
z.isProxy;
z.isReactive;
z.isReadonly;
z.isRef;
z.isRuntimeOnly;
z.isShallow;
z.isVNode;
const Oa = z.markRaw;
z.mergeDefaults;
z.mergeModels;
z.mergeProps;
const Ce = z.nextTick;
z.nodeOps;
const D = z.normalizeClass;
z.normalizeProps;
const Vn = z.normalizeStyle;
z.onActivated;
z.onBeforeMount;
const Es = z.onBeforeUnmount;
z.onBeforeUpdate;
z.onDeactivated;
z.onErrorCaptured;
const Ps = z.onMounted;
z.onRenderTracked;
z.onRenderTriggered;
z.onScopeDispose;
z.onServerPrefetch;
z.onUnmounted;
z.onUpdated;
z.onWatcherCleanup;
const at = z.openBlock;
z.patchProp;
z.popScopeId;
z.provide;
z.proxyRefs;
z.pushScopeId;
z.queuePostFlushCb;
z.reactive;
z.readonly;
const ht = z.ref;
z.registerRuntimeCompiler;
z.render;
const Se = z.renderList;
z.renderSlot;
z.resolveComponent;
z.resolveDirective;
z.resolveDynamicComponent;
z.resolveFilter;
z.resolveTransitionHooks;
z.setBlockTracking;
z.setDevtoolsHook;
z.setTransitionHooks;
z.shallowReactive;
z.shallowReadonly;
z.shallowRef;
z.ssrContextKey;
z.ssrUtils;
z.stop;
const st = z.toDisplayString;
z.toHandlerKey;
z.toHandlers;
z.toRaw;
z.toRef;
z.toRefs;
z.toValue;
z.transformVNodeArgs;
z.triggerRef;
const ot = z.unref;
z.useAttrs;
const Ms = z.useCssModule;
z.useCssVars;
z.useHost;
z.useId;
z.useModel;
z.useSSRContext;
z.useShadowRoot;
z.useSlots;
z.useTemplateRef;
z.useTransitionState;
const hd = z.vModelCheckbox;
z.vModelDynamic;
z.vModelRadio;
z.vModelSelect;
const Wn = z.vModelText, Yn = z.vShow;
z.version;
z.warn;
const qn = z.watch;
z.watchEffect;
z.watchPostEffect;
z.watchSyncEffect;
z.withAsyncContext;
z.withCtx;
z.withDefaults;
const ze = z.withDirectives, Ts = z.withKeys;
z.withMemo;
const Re = z.withModifiers;
z.withScopeId;
function md(t) {
  for (var e = [], r = 1; r < arguments.length; r++)
    e[r - 1] = arguments[r];
  return e.map(function(n) {
    return n.split(" ").map(function(a) {
      return a ? "" + t + a : "";
    }).join(" ");
  }).join(" ");
}
function yd(t, e) {
  return e.replace(/([^}{]*){/gm, function(r, n) {
    return n.replace(/\.([^{,\s\d.]+)/g, "." + t + "$1") + "{";
  });
}
function Ge(t, e) {
  return function(r) {
    r && (t[e] = r);
  };
}
function ks(t, e, r) {
  return function(n) {
    n && (t[e][r] = n);
  };
}
function Co(t, e) {
  return function(r) {
    var n = r.prototype;
    t.forEach(function(a) {
      e(n, a);
    });
  };
}
function bd(t, e) {
  return e === void 0 && (e = {}), function(r, n) {
    t.forEach(function(a) {
      var i = e[a] || a;
      i in r || (r[i] = function() {
        for (var o, s = [], l = 0; l < arguments.length; l++)
          s[l] = arguments[l];
        var u = (o = this[n])[a].apply(o, s);
        return u === this[n] ? this : u;
      });
    });
  };
}
var xd = "function", Cd = "object", wd = "string", Sd = "number", Ci = "undefined", Rs = typeof window !== Ci, Dd = typeof document !== Ci && document, Ed = [{
  open: "(",
  close: ")"
}, {
  open: '"',
  close: '"'
}, {
  open: "'",
  close: "'"
}, {
  open: '\\"',
  close: '\\"'
}, {
  open: "\\'",
  close: "\\'"
}], Yt = 1e-7, kn = {
  cm: function(t) {
    return t * 96 / 2.54;
  },
  mm: function(t) {
    return t * 96 / 254;
  },
  in: function(t) {
    return t * 96;
  },
  pt: function(t) {
    return t * 96 / 72;
  },
  pc: function(t) {
    return t * 96 / 6;
  },
  "%": function(t, e) {
    return t * e / 100;
  },
  vw: function(t, e) {
    return e === void 0 && (e = window.innerWidth), t / 100 * e;
  },
  vh: function(t, e) {
    return e === void 0 && (e = window.innerHeight), t / 100 * e;
  },
  vmax: function(t, e) {
    return e === void 0 && (e = Math.max(window.innerWidth, window.innerHeight)), t / 100 * e;
  },
  vmin: function(t, e) {
    return e === void 0 && (e = Math.min(window.innerWidth, window.innerHeight)), t / 100 * e;
  }
};
function Pd() {
  for (var t = 0, e = 0, r = arguments.length; e < r; e++) t += arguments[e].length;
  for (var n = Array(t), a = 0, e = 0; e < r; e++) for (var i = arguments[e], o = 0, s = i.length; o < s; o++, a++) n[a] = i[o];
  return n;
}
function Un(t, e, r, n) {
  return (t * n + e * r) / (r + n);
}
function la(t) {
  return typeof t === Ci;
}
function Pe(t) {
  return t && typeof t === Cd;
}
function Xt(t) {
  return Array.isArray(t);
}
function ue(t) {
  return typeof t === wd;
}
function kr(t) {
  return typeof t === Sd;
}
function wi(t) {
  return typeof t === xd;
}
function Md(t, e) {
  var r = t === "" || t == " ", n = e === "" || e == " ";
  return n && r || t === e;
}
function $s(t, e, r, n, a) {
  var i = Si(t, e, r);
  return i ? r : Td(t, e, r + 1, n, a);
}
function Si(t, e, r) {
  if (!t.ignore)
    return null;
  var n = e.slice(Math.max(r - 3, 0), r + 3).join("");
  return new RegExp(t.ignore).exec(n);
}
function Td(t, e, r, n, a) {
  for (var i = function(u) {
    var d = e[u].trim();
    if (d === t.close && !Si(t, e, u))
      return {
        value: u
      };
    var f = u, c = de(a, function(v) {
      var g = v.open;
      return g === d;
    });
    if (c && (f = $s(c, e, u, n, a)), f === -1)
      return o = u, "break";
    u = f, o = u;
  }, o, s = r; s < n; ++s) {
    var l = i(s);
    if (s = o, typeof l == "object") return l.value;
    if (l === "break") break;
  }
  return -1;
}
function Di(t, e) {
  var r = ue(e) ? {
    separator: e
  } : e, n = r.separator, a = n === void 0 ? "," : n, i = r.isSeparateFirst, o = r.isSeparateOnlyOpenClose, s = r.isSeparateOpenClose, l = s === void 0 ? o : s, u = r.openCloseCharacters, d = u === void 0 ? Ed : u, f = d.map(function(E) {
    var T = E.open, R = E.close;
    return T === R ? T : T + "|" + R;
  }).join("|"), c = "(\\s*" + a + "\\s*|" + f + "|\\s+)", v = new RegExp(c, "g"), g = t.split(v).filter(function(E) {
    return E && E !== "undefined";
  }), h = g.length, m = [], b = [];
  function x() {
    return b.length ? (m.push(b.join("")), b = [], !0) : !1;
  }
  for (var C = function(E) {
    var T = g[E].trim(), R = E, $ = de(d, function(A) {
      var G = A.open;
      return G === T;
    }), _ = de(d, function(A) {
      var G = A.close;
      return G === T;
    });
    if ($) {
      if (R = $s($, g, E, h, d), R !== -1 && l)
        return x() && i || (m.push(g.slice(E, R + 1).join("")), E = R, i) ? (w = E, "break") : (w = E, "continue");
    } else if (_ && !Si(_, g, E)) {
      var B = Pd(d);
      return B.splice(d.indexOf(_), 1), {
        value: Di(t, {
          separator: a,
          isSeparateFirst: i,
          isSeparateOnlyOpenClose: o,
          isSeparateOpenClose: l,
          openCloseCharacters: B
        })
      };
    } else if (Md(T, a) && !o)
      return x(), i ? (w = E, "break") : (w = E, "continue");
    R === -1 && (R = h - 1), b.push(g.slice(E, R + 1).join("")), E = R, w = E;
  }, w, M = 0; M < h; ++M) {
    var S = C(M);
    if (M = w, typeof S == "object") return S.value;
    if (S === "break") break;
  }
  return b.length && m.push(b.join("")), m;
}
function Ke(t) {
  return Di(t, "");
}
function ur(t) {
  return Di(t, ",");
}
function Is(t) {
  var e = /([^(]*)\(([\s\S]*)\)([\s\S]*)/g.exec(t);
  return !e || e.length < 4 ? {} : {
    prefix: e[1],
    value: e[2],
    suffix: e[3]
  };
}
function fn(t) {
  var e = /^([^\d|e|\-|\+]*)((?:\d|\.|-|e-|e\+)+)(\S*)$/g.exec(t);
  if (!e)
    return {
      prefix: "",
      unit: "",
      value: NaN
    };
  var r = e[1], n = e[2], a = e[3];
  return {
    prefix: r,
    unit: a,
    value: parseFloat(n)
  };
}
function kd(t) {
  return t.replace(/[\s-_]+([^\s-_])/g, function(e, r) {
    return r.toUpperCase();
  });
}
function Xn(t, e) {
  return t.replace(/([a-z])([A-Z])/g, function(r, n, a) {
    return "" + n + e + a.toLowerCase();
  });
}
function on() {
  return Date.now ? Date.now() : (/* @__PURE__ */ new Date()).getTime();
}
function Fe(t, e, r) {
  r === void 0 && (r = -1);
  for (var n = t.length, a = 0; a < n; ++a)
    if (e(t[a], a, t))
      return a;
  return r;
}
function de(t, e, r) {
  var n = Fe(t, e);
  return n > -1 ? t[n] : r;
}
var Os = /* @__PURE__ */ (function() {
  var t = on(), e = Rs && (window.requestAnimationFrame || window.webkitRequestAnimationFrame || window.mozRequestAnimationFrame || window.msRequestAnimationFrame);
  return e ? e.bind(window) : function(r) {
    var n = on(), a = setTimeout(function() {
      r(n - t);
    }, 1e3 / 60);
    return a;
  };
})(), Rd = /* @__PURE__ */ (function() {
  var t = Rs && (window.cancelAnimationFrame || window.webkitCancelAnimationFrame || window.mozCancelAnimationFrame || window.msCancelAnimationFrame);
  return t ? t.bind(window) : function(e) {
    clearTimeout(e);
  };
})();
function He(t) {
  return Object.keys(t);
}
function $d(t) {
  var e = He(t);
  return e.map(function(r) {
    return t[r];
  });
}
function Ot(t, e) {
  var r = fn(t), n = r.value, a = r.unit;
  if (Pe(e)) {
    var i = e[a];
    if (i) {
      if (wi(i))
        return i(n);
      if (kn[a])
        return kn[a](n, i);
    }
  } else if (a === "%")
    return n * e / 100;
  return kn[a] ? kn[a](n) : n;
}
function qa(t, e, r) {
  return Math.max(e, Math.min(t, r));
}
function wo(t, e, r, n) {
  return n === void 0 && (n = t[0] / t[1]), [[Ct(e[0], Yt), Ct(e[0] / n, Yt)], [Ct(e[1] * n, Yt), Ct(e[1], Yt)]].filter(function(a) {
    return a.every(function(i, o) {
      var s = e[o], l = Ct(s, Yt);
      return r ? i <= s || i <= l : i >= s || i >= l;
    });
  })[0] || t;
}
function As(t, e, r, n) {
  if (!n)
    return t.map(function(v, g) {
      return qa(v, e[g], r[g]);
    });
  var a = t[0], i = t[1], o = n === !0 ? a / i : n, s = wo(t, e, !1, o), l = s[0], u = s[1], d = wo(t, r, !0, o), f = d[0], c = d[1];
  return a < l || i < u ? (a = l, i = u) : (a > f || i > c) && (a = f, i = c), [a, i];
}
function Id(t) {
  for (var e = t.length, r = 0, n = e - 1; n >= 0; --n)
    r += t[n];
  return r;
}
function Ua(t) {
  for (var e = t.length, r = 0, n = e - 1; n >= 0; --n)
    r += t[n];
  return e ? r / e : 0;
}
function Vt(t, e) {
  var r = e[0] - t[0], n = e[1] - t[1], a = Math.atan2(n, r);
  return a >= 0 ? a : a + Math.PI * 2;
}
function Od(t) {
  return [0, 1].map(function(e) {
    return Ua(t.map(function(r) {
      return r[e];
    }));
  });
}
function So(t) {
  var e = Od(t), r = Vt(e, t[0]), n = Vt(e, t[1]);
  return r < n && n - r < Math.PI || r > n && n - r < -Math.PI ? 1 : -1;
}
function Ne(t, e) {
  return Math.sqrt(Math.pow((e ? e[0] : 0) - t[0], 2) + Math.pow((e ? e[1] : 0) - t[1], 2));
}
function Ct(t, e) {
  if (!e)
    return t;
  var r = 1 / e;
  return Math.round(t / e) / r;
}
function Do(t, e) {
  return t.forEach(function(r, n) {
    t[n] = Ct(t[n], e);
  }), t;
}
function Ad(t) {
  for (var e = [], r = 0; r < t; ++r)
    e.push(r);
  return e;
}
function _s(t) {
  return t.reduce(function(e, r) {
    return e.concat(r);
  }, []);
}
function Bs(t, e) {
  t.indexOf(e) === -1 && t.push(e);
}
function Ut(t, e) {
  return t.classList ? t.classList.contains(e) : !!t.className.match(new RegExp("(\\s|^)" + e + "(\\s|$)"));
}
function zs(t, e) {
  t.classList ? t.classList.add(e) : t.className += " " + e;
}
function Gs(t, e) {
  if (t.classList)
    t.classList.remove(e);
  else {
    var r = new RegExp("(\\s|^)" + e + "(\\s|$)");
    t.className = t.className.replace(r, " ");
  }
}
function te(t, e, r, n) {
  t.addEventListener(e, r, n);
}
function qt(t, e, r, n) {
  t.removeEventListener(e, r, n);
}
function Br(t) {
  return t?.ownerDocument || Dd;
}
function Ei(t) {
  return Br(t).documentElement;
}
function tr(t) {
  return Br(t).body;
}
function Ue(t) {
  var e;
  return ((e = t?.ownerDocument) === null || e === void 0 ? void 0 : e.defaultView) || window;
}
function Ns(t) {
  return t && "postMessage" in t && "blur" in t && "self" in t;
}
function zr(t) {
  return Pe(t) && t.nodeName && t.nodeType && "ownerDocument" in t;
}
var _d = /* @__PURE__ */ (function() {
  function t() {
    this.keys = [], this.values = [];
  }
  var e = t.prototype;
  return e.get = function(r) {
    return this.values[this.keys.indexOf(r)];
  }, e.set = function(r, n) {
    var a = this.keys, i = this.values, o = a.indexOf(r), s = o === -1 ? a.length : o;
    a[s] = r, i[s] = n;
  }, t;
})(), Bd = /* @__PURE__ */ (function() {
  function t() {
    this.object = {};
  }
  var e = t.prototype;
  return e.get = function(r) {
    return this.object[r];
  }, e.set = function(r, n) {
    this.object[r] = n;
  }, t;
})(), zd = typeof Map == "function", Gd = /* @__PURE__ */ (function() {
  function t() {
  }
  var e = t.prototype;
  return e.connect = function(r, n) {
    this.prev = r, this.next = n, r && (r.next = this), n && (n.prev = this);
  }, e.disconnect = function() {
    var r = this.prev, n = this.next;
    r && (r.next = n), n && (n.prev = r);
  }, e.getIndex = function() {
    for (var r = this, n = -1; r; )
      r = r.prev, ++n;
    return n;
  }, t;
})();
function Nd(t, e) {
  var r = [], n = [];
  return t.forEach(function(a) {
    var i = a[0], o = a[1], s = new Gd();
    r[i] = s, n[o] = s;
  }), r.forEach(function(a, i) {
    a.connect(r[i - 1]);
  }), t.filter(function(a, i) {
    return !e[i];
  }).map(function(a, i) {
    var o = a[0], s = a[1];
    if (o === s)
      return [0, 0];
    var l = r[o], u = n[s - 1], d = l.getIndex();
    l.disconnect(), u ? l.connect(u, u.next) : l.connect(void 0, r[0]);
    var f = l.getIndex();
    return [d, f];
  });
}
var Ld = /* @__PURE__ */ (function() {
  function t(r, n, a, i, o, s, l, u) {
    this.prevList = r, this.list = n, this.added = a, this.removed = i, this.changed = o, this.maintained = s, this.changedBeforeAdded = l, this.fixed = u;
  }
  var e = t.prototype;
  return Object.defineProperty(e, "ordered", {
    get: function() {
      return this.cacheOrdered || this.caculateOrdered(), this.cacheOrdered;
    },
    enumerable: !0,
    configurable: !0
  }), Object.defineProperty(e, "pureChanged", {
    get: function() {
      return this.cachePureChanged || this.caculateOrdered(), this.cachePureChanged;
    },
    enumerable: !0,
    configurable: !0
  }), e.caculateOrdered = function() {
    var r = Nd(this.changedBeforeAdded, this.fixed), n = this.changed, a = [];
    this.cacheOrdered = r.filter(function(i, o) {
      var s = i[0], l = i[1], u = n[o], d = u[0], f = u[1];
      if (s !== l)
        return a.push([d, f]), !0;
    }), this.cachePureChanged = a;
  }, t;
})();
function vn(t, e, r) {
  var n = zd ? Map : r ? Bd : _d, a = r || function(x) {
    return x;
  }, i = [], o = [], s = [], l = t.map(a), u = e.map(a), d = new n(), f = new n(), c = [], v = [], g = {}, h = [], m = 0, b = 0;
  return l.forEach(function(x, C) {
    d.set(x, C);
  }), u.forEach(function(x, C) {
    f.set(x, C);
  }), l.forEach(function(x, C) {
    var w = f.get(x);
    typeof w > "u" ? (++b, o.push(C)) : g[w] = b;
  }), u.forEach(function(x, C) {
    var w = d.get(x);
    typeof w > "u" ? (i.push(C), ++m) : (s.push([w, C]), b = g[C] || 0, c.push([w - b, C - m]), v.push(C === w), w !== C && h.push([w, C]));
  }), o.reverse(), new Ld(t, e, i, o, h, s, c, v);
}
var Fd = /* @__PURE__ */ (function() {
  function t(r, n) {
    r === void 0 && (r = []), this.findKeyCallback = n, this.list = [].slice.call(r);
  }
  var e = t.prototype;
  return e.update = function(r) {
    var n = [].slice.call(r), a = vn(this.list, n, this.findKeyCallback);
    return this.list = n, a;
  }, t;
})(), Ka = function(t, e) {
  return Ka = Object.setPrototypeOf || { __proto__: [] } instanceof Array && function(r, n) {
    r.__proto__ = n;
  } || function(r, n) {
    for (var a in n) Object.prototype.hasOwnProperty.call(n, a) && (r[a] = n[a]);
  }, Ka(t, e);
};
function pn(t, e) {
  if (typeof e != "function" && e !== null)
    throw new TypeError("Class extends value " + String(e) + " is not a constructor or null");
  Ka(t, e);
  function r() {
    this.constructor = t;
  }
  t.prototype = e === null ? Object.create(e) : (r.prototype = e.prototype, new r());
}
var $e = function() {
  return $e = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, $e.apply(this, arguments);
};
function Ls(t, e) {
  var r = {};
  for (var n in t) Object.prototype.hasOwnProperty.call(t, n) && e.indexOf(n) < 0 && (r[n] = t[n]);
  if (t != null && typeof Object.getOwnPropertySymbols == "function")
    for (var a = 0, n = Object.getOwnPropertySymbols(t); a < n.length; a++)
      e.indexOf(n[a]) < 0 && Object.prototype.propertyIsEnumerable.call(t, n[a]) && (r[n[a]] = t[n[a]]);
  return r;
}
function Eo(t, e, r) {
  for (var n = 0, a = e.length, i; n < a; n++)
    (i || !(n in e)) && (i || (i = Array.prototype.slice.call(e, 0, n)), i[n] = e[n]);
  return t.concat(i || Array.prototype.slice.call(e));
}
function Po(t) {
  var e = 0;
  return t.map(function(r) {
    return r == null ? "$compat".concat(++e) : "".concat(r);
  });
}
function Fs(t) {
  var e = [];
  return t.forEach(function(r) {
    e = e.concat(Xt(r) ? Fs(r) : r);
  }), e;
}
function Aa(t, e) {
  if (!e)
    return t;
  for (var r in e)
    la(t[r]) && (t[r] = e[r]);
  return t;
}
function Kn(t, e) {
  if (t === e)
    return !1;
  for (var r in t)
    if (!(r in e))
      return !0;
  for (var r in e)
    if (t[r] !== e[r])
      return !0;
  return !1;
}
function Mo(t) {
  var e = t.className, r = Ls(t, ["className"]);
  return e != null && (r.class = e), delete r.style, delete r.children, r;
}
function To(t) {
  var e = {}, r = {};
  for (var n in t)
    n.indexOf("on") === 0 ? r[n] = t[n] : e[n] = t[n];
  return [e, r];
}
function ua(t) {
  if (!t)
    return null;
  var e = t.b;
  return zr(e) ? e : ua(t.c);
}
function Hs(t) {
  var e = t.parentNode;
  e && e.removeChild(t);
}
function Vs(t) {
  t.forEach(function(e) {
    e();
  });
}
function Hd() {
  return this.constructor(this.props, this.context);
}
var Pi = 0, da = /* @__PURE__ */ (function() {
  function t(r, n, a, i, o, s, l) {
    l === void 0 && (l = {}), this.t = r, this.d = n, this.k = a, this.i = i, this.c = o, this.ref = s, this.ps = l, this.typ = "prov", this._ps = [], this._cs = {}, this._hyd = null, this._sel = !1;
  }
  var e = t.prototype;
  return e.s = function() {
    return !0;
  }, e.u = function(r, n, a, i, o) {
    var s = this, l = s.d, u = $d(n).filter(function(g) {
      return g.$_req;
    }), d = Fs(u.map(function(g) {
      return g.$_subs;
    })), f = de(d, function(g) {
      return g.d === l;
    });
    if (s.b && !ue(a) && !o && !s.s(a.props, i) && !f) {
      var c = d.reduce(function(g, h) {
        var m = h.d;
        return g[0] ? g[0].d === m && g.push(h) : m > l && g.push(h), g;
      }, []);
      return c.forEach(function(g) {
        gn(g, g._ps, [g.o], r, n, !0);
      }), !1;
    }
    s.o = a, s.ss(i);
    var v = s.ps;
    return ue(a) || (s.ps = a.props, s.ref = a.ref), Mi(this), s.r(r, n, s.b ? v : {}, i), !0;
  }, e.md = function() {
    this.rr();
  }, e.ss = function() {
  }, e.ud = function() {
    this.rr();
  }, e.rr = function() {
    var r = this, n = r.ref, a = r.fr;
    n && n(a ? a.current : r.b);
  }, t;
})();
function Ws() {
  return Object.__CROACT_CURRENT_INSTNACE__;
}
function Vd() {
  return Pi;
}
function Wd(t) {
  Pi = t;
}
function Mi(t) {
  return Object.__CROACT_CURRENT_INSTNACE__ = t, Pi = 0, t;
}
var Ti = /* @__PURE__ */ (function() {
  function t(r, n) {
    r === void 0 && (r = {}), this.props = r, this.context = n, this.state = {}, this.$_timer = 0, this.$_state = {}, this.$_subs = [], this.$_cs = {};
  }
  var e = t.prototype;
  return e.render = function() {
    return null;
  }, e.shouldComponentUpdate = function(r, n) {
    return this.props !== r || this.state !== n;
  }, e.setState = function(r, n, a) {
    var i = this;
    i.$_timer || (i.$_state = {}), clearTimeout(i.$_timer), i.$_timer = 0, i.$_state = $e($e({}, i.$_state), r), a ? i.$_setState(n, a) : i.$_timer = window.setTimeout(function() {
      i.$_timer = 0, i.$_setState(n, a);
    });
  }, e.forceUpdate = function(r) {
    this.setState({}, r, !0);
  }, e.componentDidMount = function() {
  }, e.componentDidUpdate = function(r, n) {
  }, e.componentWillUnmount = function() {
  }, e.$_setState = function(r, n) {
    var a = [], i = this.$_p, o = gn(i.c, [i], [i.o], a, i._cs, $e($e({}, this.state), this.$_state), n);
    o && (r && a.push(r), Vs(a), Mi(null));
  }, t;
})(), Ys = /* @__PURE__ */ (function(t) {
  pn(e, t);
  function e() {
    return t !== null && t.apply(this, arguments) || this;
  }
  var r = e.prototype;
  return r.shouldComponentUpdate = function(n, a) {
    return Kn(this.props, n) || Kn(this.state, a);
  }, e;
})(Ti);
function Xs(t) {
  var e = function(r) {
    e.current = r;
  };
  return e.current = t, e;
}
function Yd(t) {
  return t._fr = !0, t;
}
function Xd(t, e, r, n) {
  var a, i;
  return !((a = t?.prototype) === null || a === void 0) && a.render ? i = new t(e, r) : (i = new Ti(e, r), i.constructor = t, t._fr ? (n.fr = Xs(), i.render = function() {
    return this.constructor(this.props, n.fr);
  }) : i.render = Hd), i.$_p = n, i;
}
var jd = /* @__PURE__ */ (function(t) {
  pn(e, t);
  function e(n, a, i, o, s, l, u) {
    u === void 0 && (u = {});
    var d = t.call(this, n, a, i, o, s, l, Aa(u, n.defaultProps)) || this;
    return d.typ = "comp", d._usefs = [], d._uefs = [], d._defs = [], d;
  }
  var r = e.prototype;
  return r.s = function(n, a) {
    var i = this.b;
    return i.shouldComponentUpdate(Aa(n, this.t.defaultProps), a || i.state) !== !1;
  }, r.r = function(n, a, i) {
    var o, s, l = this, u = l.t;
    l.ps = Aa(l.ps, l.t.defaultProps);
    var d = l.ps, f = !l.b, c = u.contextType, v = l.b, g = c?.get(l);
    l._cs = a, f ? (v = Xd(u, d, g, l), l.b = v) : (v.props = d, v.context = g);
    var h = v.state;
    l._usefs = [], l._uefs = [];
    var m = v.render();
    ((s = (o = m?.props) === null || o === void 0 ? void 0 : o.children) === null || s === void 0 ? void 0 : s.length) === 0 && (m.props.children = l.ps.children);
    var b = $e($e({}, a), v.$_cs);
    gn(l, l._ps, m ? [m] : [], n, b), f ? l._uefs.push(function() {
      c?.register(l), v.componentDidMount();
    }) : l._uefs.push(function() {
      v.componentDidUpdate(i, h);
    }), n.push(function() {
      l._usefs.forEach(function(x) {
        x();
      }), f ? l.md() : l.ud(), l._defs = l._uefs.map(function(x) {
        return x();
      });
    });
  }, r.ss = function(n) {
    var a = this.b;
    !a || !n || (a.state = n);
  }, r.un = function() {
    var n, a = this;
    a._ps.forEach(function(o) {
      o.un();
    });
    var i = a.t;
    (n = i.contextType) === null || n === void 0 || n.unregister(a), clearTimeout(a.b.$_timer), a._defs.forEach(function(o) {
      o && o();
    }), a.b.componentWillUnmount();
  }, e;
})(da);
function qd(t, e, r) {
  var n = ki(Mo(t), Mo(e)), a = n.added, i = n.removed, o = n.changed;
  for (var s in a)
    r.setAttribute(s, a[s]);
  for (var l in o)
    r.setAttribute(l, o[l][1]);
  for (var u in i)
    r.removeAttribute(u);
}
function Ud(t, e, r) {
  var n = ki(t, e), a = n.added, i = n.removed;
  for (var o in i)
    r.e(o, !0);
  for (var s in a)
    r.e(s);
}
function ki(t, e) {
  var r = He(t), n = He(e), a = vn(r, n, function(l) {
    return l;
  }), i = {}, o = {}, s = {};
  return a.added.forEach(function(l) {
    var u = n[l];
    i[u] = e[u];
  }), a.removed.forEach(function(l) {
    var u = r[l];
    o[u] = t[u];
  }), a.maintained.forEach(function(l) {
    var u = l[0], d = r[u], f = [t[d], e[d]];
    t[d] !== e[d] && (s[d] = f);
  }), {
    added: i,
    removed: o,
    changed: s
  };
}
function Kd(t, e, r) {
  var n = r.style, a = ki(t, e), i = a.added, o = a.removed, s = a.changed;
  for (var l in i) {
    var u = Xn(l, "-");
    n.setProperty(u, i[l]);
  }
  for (var l in s) {
    var d = Xn(l, "-");
    n.setProperty(d, s[l][1]);
  }
  for (var l in o) {
    var f = Xn(l, "-");
    n.removeProperty(f);
  }
}
function Zd(t) {
  return t.replace(/^on/g, "").toLowerCase();
}
var Jd = /* @__PURE__ */ (function(t) {
  pn(e, t);
  function e() {
    var n = t !== null && t.apply(this, arguments) || this;
    return n.typ = "elem", n._es = {}, n._svg = !1, n;
  }
  var r = e.prototype;
  return r.e = function(n, a) {
    var i = this, o = i._es, s = i.b, l = Zd(n);
    a ? (qt(s, l, o[n]), delete o[n]) : (o[n] = function(u) {
      var d, f;
      (f = (d = i.ps)[n]) === null || f === void 0 || f.call(d, u);
    }, te(s, l, o[n]));
  }, r.s = function(n) {
    return Kn(this.ps, n);
  }, r.r = function(n, a, i) {
    var o, s = this, l = !s.b, u = s.ps;
    if (l) {
      var d = ua(s.c), f = !1;
      s._svg || s.t === "svg" ? f = !0 : f = d && d.ownerSVGElement, s._svg = f;
      var c = (o = s._hyd) === null || o === void 0 ? void 0 : o.splice(0, 1)[0], v = s.t;
      if (c)
        s._hyd = [].slice.call(c.children || []);
      else {
        var g = Br(d);
        f ? c = g.createElementNS("http://www.w3.org/2000/svg", v) : c = g.createElement(v);
      }
      s.b = c;
    }
    gn(s, s._ps, u.children, n, a);
    var h = s.b, m = To(i), b = m[0], x = m[1], C = To(u), w = C[0], M = C[1];
    return qd(b, w, h), Ud(x, M, s), Kd(i.style || {}, u.style || {}, h), n.push(function() {
      l ? s.md() : s.ud();
    }), !0;
  }, r.un = function() {
    var n = this, a = n._es, i = n.b;
    for (var o in a)
      qt(i, o, a[o]);
    n._ps.forEach(function(s) {
      s.un();
    }), n._es = {}, n._sel || Hs(i);
  }, e;
})(da);
function sn(t) {
  if (!t || zr(t))
    return t;
  var e = t.$_p._ps;
  return e.length ? sn(e[0].b) : null;
}
function js(t) {
  if (t) {
    if (t.b && zr(t.b))
      return t;
    var e = t._ps;
    return e.length ? js(e[0]) : null;
  }
}
function De(t, e) {
  for (var r = [], n = 2; n < arguments.length; n++)
    r[n - 2] = arguments[n];
  var a = e || {}, i = a.key, o = a.ref, s = Ls(a, ["key", "ref"]);
  return {
    type: t,
    key: i,
    ref: o,
    props: $e($e({}, s), {
      children: _s(r).filter(function(l) {
        return l != null && l !== !1;
      })
    })
  };
}
var qs = /* @__PURE__ */ (function(t) {
  pn(e, t);
  function e(n, a) {
    a === void 0 && (a = 0);
    var i = t.call(this, "container", a, "container", 0, null) || this;
    return i.typ = "container", i.b = n, i;
  }
  var r = e.prototype;
  return r.r = function() {
    return !0;
  }, r.un = function() {
  }, e;
})(da), Qd = /* @__PURE__ */ (function(t) {
  pn(e, t);
  function e() {
    var n = t !== null && t.apply(this, arguments) || this;
    return n.typ = "text", n;
  }
  var r = e.prototype;
  return r.r = function(n) {
    var a, i = this, o = !i.b;
    if (o) {
      var s = ua(i.c), l = (a = i._hyd) === null || a === void 0 ? void 0 : a.splice(0, 1)[0];
      i.b = l || Br(s).createTextNode(i.t.replace("text_", ""));
    }
    return n.push(function() {
      o ? i.md() : i.ud();
    }), !0;
  }, r.un = function() {
    Hs(this.b);
  }, e;
})(da);
function tc(t, e, r) {
  var n = r.map(function(l) {
    return ue(l) ? null : l.key;
  }), a = Po(e.map(function(l) {
    return l.k;
  })), i = Po(n), o = vn(a, i, function(l) {
    return l;
  });
  o.removed.forEach(function(l) {
    e.splice(l, 1)[0].un();
  }), o.ordered.forEach(function(l) {
    var u = l[0], d = l[1], f = e.splice(u, 1)[0];
    e.splice(d, 0, f);
    var c = sn(f.b), v = sn(e[d + 1] && e[d + 1].b);
    c && c.parentNode.insertBefore(c, v);
  }), o.added.forEach(function(l) {
    e.splice(l, 0, ko(r[l], n[l], l, t));
  });
  var s = o.maintained.filter(function(l) {
    l[0];
    var u = l[1], d = r[u], f = e[u], c = ue(d) ? "text_".concat(d) : d.type;
    return c !== f.t ? (f.un(), e.splice(u, 1, ko(d, n[u], u, t)), !0) : (f.i = u, !1);
  });
  return Eo(Eo([], o.added, !0), s.map(function(l) {
    l[0];
    var u = l[1];
    return u;
  }));
}
function ec(t, e) {
  for (var r = t._ps, n = r.length, a = e.i + 1; a < n; ++a) {
    var i = sn(r[a].b);
    if (i)
      return i;
  }
  return null;
}
function ko(t, e, r, n) {
  var a = n.d + 1;
  if (ue(t) || kr(t))
    return new Qd("text_".concat(t), a, e, r, n, null, {});
  var i = t.type, o = typeof i == "string" ? Jd : jd;
  return new o(i, a, e, r, n, t.ref, t.props);
}
function gn(t, e, r, n, a, i, o) {
  var s = tc(t, e, r), l = t._hyd, u = e.filter(function(f, c) {
    return f._hyd = l, f.u(n, a, r[c], i, o);
  });
  t.typ === "container" && t._sel && e.forEach(function(f) {
    var c = js(f);
    c && (c._sel = !0);
  }), t._hyd = null;
  var d = ua(t);
  return d && s.reverse().forEach(function(f) {
    var c = e[f], v = sn(c.b);
    if (v && d !== v && !v.parentNode) {
      var g = ec(t, c);
      d.insertBefore(v, g);
    }
  }), u.length > 0;
}
function rc(t, e, r, n) {
  r === void 0 && (r = e.__CROACT__), n === void 0 && (n = {});
  var a = !!r;
  r || (r = new qs(e));
  var i = [];
  return gn(r, r._ps, t ? [t] : [], i, n, void 0, void 0), Vs(i), Mi(null), a || (e.__CROACT__ = r), r;
}
function Ro(t, e, r) {
  return !r && t && (r = new qs(e.parentElement), r._hyd = [e], r._sel = !0), rc(t, e, r), r;
}
function Us(t) {
  var e = Ws(), r = e._hs || (e._hs = []), n = Vd(), a = r[n];
  if (Wd(n + 1), a) {
    if (!Kn(a.deps, t.deps))
      return a.updated = !1, a;
    r[n] = t;
  } else
    r.push(t);
  return t.value = t.func(), t.updated = !0, t;
}
function nc(t, e) {
  var r = Us({
    func: t,
    deps: e
  });
  return r.value;
}
function ac(t) {
  return nc(function() {
    return Xs(t);
  }, []);
}
function Ks(t, e, r) {
  var n = Ws(), a = Us({
    func: function() {
      return t;
    },
    deps: e
  }), i = r ? n._usefs : n._uefs;
  a.updated ? i.push(function() {
    return a.effect && a.effect(), a.effect = t(), a.effect;
  }) : i.push(function() {
    return a.effect;
  });
}
function ic(t, e, r) {
  Ks(function() {
    t?.(e());
  }, r, !0);
}
function Ri(t, e) {
  for (var r = t.length, n = 0; n < r; ++n)
    if (e(t[n], n))
      return !0;
  return !1;
}
function Zs(t, e) {
  for (var r = t.length, n = 0; n < r; ++n)
    if (e(t[n], n))
      return t[n];
  return null;
}
function Js(t) {
  var e = t;
  if (typeof e > "u") {
    if (typeof navigator > "u" || !navigator)
      return "";
    e = navigator.userAgent || "";
  }
  return e.toLowerCase();
}
function $i(t, e) {
  try {
    return new RegExp(t, "g").exec(e);
  } catch {
    return null;
  }
}
function oc() {
  if (typeof navigator > "u" || !navigator || !navigator.userAgentData)
    return !1;
  var t = navigator.userAgentData, e = t.brands || t.uaList;
  return !!(e && e.length);
}
function sc(t, e) {
  var r = $i("(" + t + ")((?:\\/|\\s|:)([0-9|\\.|_]+))", e);
  return r ? r[3] : "";
}
function Za(t) {
  return t.replace(/_/g, ".");
}
function Ur(t, e) {
  var r = null, n = "-1";
  return Ri(t, function(a) {
    var i = $i("(" + a.test + ")((?:\\/|\\s|:)([0-9|\\.|_]+))?", e);
    return !i || a.brand ? !1 : (r = a, n = i[3] || "-1", a.versionAlias ? n = a.versionAlias : a.versionTest && (n = sc(a.versionTest.toLowerCase(), e) || n), n = Za(n), !0);
  }), {
    preset: r,
    version: n
  };
}
function Rn(t, e) {
  var r = {
    brand: "",
    version: "-1"
  };
  return Ri(t, function(n) {
    var a = Qs(e, n);
    return a ? (r.brand = n.id, r.version = n.versionAlias || a.version, r.version !== "-1") : !1;
  }), r;
}
function Qs(t, e) {
  return Zs(t, function(r) {
    var n = r.brand;
    return $i("" + e.test, n.toLowerCase());
  });
}
var tl = [{
  test: "phantomjs",
  id: "phantomjs"
}, {
  test: "whale",
  id: "whale"
}, {
  test: "edgios|edge|edg",
  id: "edge"
}, {
  test: "msie|trident|windows phone",
  id: "ie",
  versionTest: "iemobile|msie|rv"
}, {
  test: "miuibrowser",
  id: "miui browser"
}, {
  test: "samsungbrowser",
  id: "samsung internet"
}, {
  test: "samsung",
  id: "samsung internet",
  versionTest: "version"
}, {
  test: "chrome|crios",
  id: "chrome"
}, {
  test: "firefox|fxios",
  id: "firefox"
}, {
  test: "android",
  id: "android browser",
  versionTest: "version"
}, {
  test: "safari|iphone|ipad|ipod",
  id: "safari",
  versionTest: "version"
}], el = [{
  test: "(?=.*applewebkit/(53[0-7]|5[0-2]|[0-4]))(?=.*\\schrome)",
  id: "chrome",
  versionTest: "chrome"
}, {
  test: "chromium",
  id: "chrome"
}, {
  test: "whale",
  id: "chrome",
  versionAlias: "-1",
  brand: !0
}], Ja = [{
  test: "applewebkit",
  id: "webkit",
  versionTest: "applewebkit|safari"
}], rl = [{
  test: "(?=(iphone|ipad))(?!(.*version))",
  id: "webview"
}, {
  test: "(?=(android|iphone|ipad))(?=.*(naver|daum|; wv))",
  id: "webview"
}, {
  // test webview
  test: "webview",
  id: "webview"
}], nl = [{
  test: "windows phone",
  id: "windows phone"
}, {
  test: "windows 2000",
  id: "window",
  versionAlias: "5.0"
}, {
  test: "windows nt",
  id: "window"
}, {
  test: "win32|windows",
  id: "window"
}, {
  test: "iphone|ipad|ipod",
  id: "ios",
  versionTest: "iphone os|cpu os"
}, {
  test: "macos|macintel|mac os x",
  id: "mac"
}, {
  test: "android|linux armv81",
  id: "android"
}, {
  test: "tizen",
  id: "tizen"
}, {
  test: "webos|web0s",
  id: "webos"
}];
function al(t) {
  return !!Ur(rl, t).preset;
}
function lc(t) {
  var e = Js(t), r = !!/mobi/g.exec(e), n = {
    name: "unknown",
    version: "-1",
    majorVersion: -1,
    webview: al(e),
    chromium: !1,
    chromiumVersion: "-1",
    webkit: !1,
    webkitVersion: "-1"
  }, a = {
    name: "unknown",
    version: "-1",
    majorVersion: -1
  }, i = Ur(tl, e), o = i.preset, s = i.version, l = Ur(nl, e), u = l.preset, d = l.version, f = Ur(el, e);
  if (n.chromium = !!f.preset, n.chromiumVersion = f.version, !n.chromium) {
    var c = Ur(Ja, e);
    n.webkit = !!c.preset, n.webkitVersion = c.version;
  }
  return u && (a.name = u.id, a.version = d, a.majorVersion = parseInt(d, 10)), o && (n.name = o.id, n.version = s, n.webview && a.name === "ios" && n.name !== "safari" && (n.webview = !1)), n.majorVersion = parseInt(n.version, 10), {
    browser: n,
    os: a,
    isMobile: r,
    isHints: !1
  };
}
function uc(t) {
  var e = navigator.userAgentData, r = (e.uaList || e.brands).slice(), n = e.mobile || !1, a = r[0], i = (e.platform || navigator.platform).toLowerCase(), o = {
    name: a.brand,
    version: a.version,
    majorVersion: -1,
    webkit: !1,
    webkitVersion: "-1",
    chromium: !1,
    chromiumVersion: "-1",
    webview: !!Rn(rl, r).brand || al(Js())
  }, s = {
    name: "unknown",
    version: "-1",
    majorVersion: -1
  };
  o.webkit = !o.chromium && Ri(Ja, function(c) {
    return Qs(r, c);
  });
  var l = Rn(el, r);
  if (o.chromium = !!l.brand, o.chromiumVersion = l.version || "-1", !o.chromium) {
    var u = Rn(Ja, r);
    o.webkit = !!u.brand, o.webkitVersion = u.version || "-1";
  }
  var d = Zs(nl, function(c) {
    return new RegExp("" + c.test, "g").exec(i);
  });
  s.name = d ? d.id : "";
  {
    var f = Rn(tl, r);
    o.name = f.brand || o.name, o.version = f.brand && t ? t.uaFullVersion : f.version;
  }
  return o.webkit && (s.name = n ? "ios" : "mac"), s.name === "ios" && o.webview && (o.version = "-1"), s.version = Za(s.version), o.version = Za(o.version), s.majorVersion = parseInt(s.version, 10), o.majorVersion = parseInt(o.version, 10), {
    browser: o,
    os: s,
    isMobile: n,
    isHints: !0
  };
}
function dc(t) {
  return oc() ? uc() : lc(t);
}
function cc(t, e, r, n, a, i) {
  for (var o = 0; o < a; ++o) {
    var s = r + o * a, l = n + o * a;
    t[s] += t[l] * i, e[s] += e[l] * i;
  }
}
function fc(t, e, r, n, a) {
  for (var i = 0; i < a; ++i) {
    var o = r + i * a, s = n + i * a, l = t[o], u = e[o];
    t[o] = t[s], t[s] = l, e[o] = e[s], e[s] = u;
  }
}
function vc(t, e, r, n, a) {
  for (var i = 0; i < n; ++i) {
    var o = r + i * n;
    t[o] /= a, e[o] /= a;
  }
}
function il(t, e, r) {
  for (var n = t.slice(), a = 0; a < r; ++a)
    n[a * r + e - 1] = 0, n[(e - 1) * r + a] = 0;
  return n[(e - 1) * (r + 1)] = 1, n;
}
function Oe(t, e) {
  e === void 0 && (e = Math.sqrt(t.length));
  for (var r = t.slice(), n = _t(e), a = 0; a < e; ++a) {
    var i = e * a + a;
    if (!Ct(r[i], Yt)) {
      for (var o = a + 1; o < e; ++o)
        if (r[e * a + o]) {
          fc(r, n, a, o, e);
          break;
        }
    }
    if (!Ct(r[i], Yt))
      return [];
    vc(r, n, a, e, r[i]);
    for (var o = 0; o < e; ++o) {
      var s = o, l = o + a * e, u = r[l];
      !Ct(u, Yt) || a === o || cc(r, n, s, a, e, -u);
    }
  }
  return n;
}
function pc(t, e) {
  e === void 0 && (e = Math.sqrt(t.length));
  for (var r = [], n = 0; n < e; ++n)
    for (var a = 0; a < e; ++a)
      r[a * e + n] = t[e * n + a];
  return r;
}
function ol(t, e) {
  e === void 0 && (e = Math.sqrt(t.length));
  for (var r = [], n = t[e * e - 1], a = 0; a < e - 1; ++a)
    r[a] = t[e * (e - 1) + a] / n;
  return r[e - 1] = 0, r;
}
function gc(t, e) {
  for (var r = _t(e), n = 0; n < e - 1; ++n)
    r[e * (e - 1) + n] = t[n] || 0;
  return r;
}
function dr(t, e) {
  for (var r = t.slice(), n = t.length; n < e - 1; ++n)
    r[n] = 0;
  return r[e - 1] = 1, r;
}
function Me(t, e, r) {
  if (e === void 0 && (e = Math.sqrt(t.length)), e === r)
    return t;
  for (var n = _t(r), a = Math.min(e, r), i = 0; i < a - 1; ++i) {
    for (var o = 0; o < a - 1; ++o)
      n[i * r + o] = t[i * e + o];
    n[(i + 1) * r - 1] = t[(i + 1) * e - 1], n[(r - 1) * r + i] = t[(e - 1) * e + i];
  }
  return n[r * r - 1] = t[e * e - 1], n;
}
function Zn(t) {
  for (var e = [], r = 1; r < arguments.length; r++)
    e[r - 1] = arguments[r];
  var n = _t(t);
  return e.forEach(function(a) {
    n = At(n, a, t);
  }), n;
}
function At(t, e, r) {
  r === void 0 && (r = Math.sqrt(t.length));
  var n = [], a = t.length / r, i = e.length / a;
  if (a) {
    if (!i)
      return t;
  } else return e;
  for (var o = 0; o < r; ++o)
    for (var s = 0; s < i; ++s) {
      n[s * r + o] = 0;
      for (var l = 0; l < a; ++l)
        n[s * r + o] += t[l * r + o] * e[s * a + l];
    }
  return n;
}
function $t(t, e) {
  for (var r = Math.min(t.length, e.length), n = t.slice(), a = 0; a < r; ++a)
    n[a] = n[a] + e[a];
  return n;
}
function gt(t, e) {
  for (var r = Math.min(t.length, e.length), n = t.slice(), a = 0; a < r; ++a)
    n[a] = n[a] - e[a];
  return n;
}
function hc(t, e) {
  return e === void 0 && (e = t.length === 6), e ? [t[0], t[1], 0, t[2], t[3], 0, t[4], t[5], 1] : t;
}
function sl(t, e) {
  return e === void 0 && (e = t.length === 9), e ? [t[0], t[1], t[3], t[4], t[6], t[7]] : t;
}
function ee(t, e, r) {
  r === void 0 && (r = e.length);
  var n = At(t, e, r), a = n[r - 1];
  return n.map(function(i) {
    return i / a;
  });
}
function mc(t, e) {
  return At(t, [1, 0, 0, 0, 0, Math.cos(e), Math.sin(e), 0, 0, -Math.sin(e), Math.cos(e), 0, 0, 0, 0, 1], 4);
}
function yc(t, e) {
  return At(t, [Math.cos(e), 0, -Math.sin(e), 0, 0, 1, 0, 0, Math.sin(e), 0, Math.cos(e), 0, 0, 0, 0, 1], 4);
}
function bc(t, e) {
  return At(t, mn(e, 4));
}
function $n(t, e) {
  var r = e[0], n = r === void 0 ? 1 : r, a = e[1], i = a === void 0 ? 1 : a, o = e[2], s = o === void 0 ? 1 : o;
  return At(t, [n, 0, 0, 0, 0, i, 0, 0, 0, 0, s, 0, 0, 0, 0, 1], 4);
}
function hn(t, e) {
  return ee(mn(e, 3), dr(t, 3));
}
function _a(t, e) {
  var r = e[0], n = r === void 0 ? 0 : r, a = e[1], i = a === void 0 ? 0 : a, o = e[2], s = o === void 0 ? 0 : o;
  return At(t, [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, n, i, s, 1], 4);
}
function $o(t, e) {
  return At(t, e, 4);
}
function mn(t, e) {
  var r = Math.cos(t), n = Math.sin(t), a = _t(e);
  return a[0] = r, a[1] = n, a[e] = -n, a[e + 1] = r, a;
}
function _t(t) {
  for (var e = t * t, r = [], n = 0; n < e; ++n)
    r[n] = n % (t + 1) ? 0 : 1;
  return r;
}
function Ii(t, e) {
  for (var r = _t(e), n = Math.min(t.length, e - 1), a = 0; a < n; ++a)
    r[(e + 1) * a] = t[a];
  return r;
}
function cr(t, e) {
  for (var r = _t(e), n = Math.min(t.length, e - 1), a = 0; a < n; ++a)
    r[e * (e - 1) + a] = t[a];
  return r;
}
function Oi(t, e, r, n, a, i, o, s) {
  var l = t[0], u = t[1], d = e[0], f = e[1], c = r[0], v = r[1], g = n[0], h = n[1], m = a[0], b = a[1], x = i[0], C = i[1], w = o[0], M = o[1], S = s[0], E = s[1], T = [l, 0, d, 0, c, 0, g, 0, u, 0, f, 0, v, 0, h, 0, 1, 0, 1, 0, 1, 0, 1, 0, 0, l, 0, d, 0, c, 0, g, 0, u, 0, f, 0, v, 0, h, 0, 1, 0, 1, 0, 1, 0, 1, -m * l, -b * l, -x * d, -C * d, -w * c, -M * c, -S * g, -E * g, -m * u, -b * u, -x * f, -C * f, -w * v, -M * v, -S * h, -E * h], R = Oe(T, 8);
  if (!R.length)
    return [];
  var $ = At(R, [m, b, x, C, w, M, S, E], 8);
  return $[8] = 1, Me(pc($), 3, 4);
}
var Qr = function() {
  return Qr = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, Qr.apply(this, arguments);
};
function xc() {
  return [
    1,
    0,
    0,
    0,
    0,
    1,
    0,
    0,
    0,
    0,
    1,
    0,
    0,
    0,
    0,
    1
  ];
}
function ln(t, e) {
  return e === void 0 && (e = 0), xr(Rr(t, e));
}
function Cc(t, e) {
  var r = ee(t, [e[0], e[1] || 0, e[2] || 0, 1], 4), n = r[3] || 1;
  return [
    r[0] / n,
    r[1] / n,
    r[2] / n
  ];
}
function xr(t) {
  var e = xc();
  return t.forEach(function(r) {
    var n = r.matrixFunction, a = r.functionValue;
    n && (e = n(e, a));
  }), e;
}
function Rr(t, e) {
  e === void 0 && (e = 0);
  var r = Xt(t) ? t : Ke(t);
  return r.map(function(n) {
    var a = Is(n), i = a.prefix, o = a.value, s = null, l = i, u = "";
    if (i === "translate" || i === "translateX" || i === "translate3d") {
      var d = Pe(e) ? Qr(Qr({}, e), { "o%": e["%"] }) : {
        "%": e,
        "o%": e
      }, f = ur(o).map(function(A, G) {
        return G === 0 && "x%" in d ? d["%"] = e["x%"] : G === 1 && "y%" in d ? d["%"] = e["y%"] : d["%"] = e["o%"], Ot(A, d);
      }), c = f[0], v = f[1], g = v === void 0 ? 0 : v, h = f[2], m = h === void 0 ? 0 : h;
      s = _a, u = [c, g, m];
    } else if (i === "translateY") {
      var b = Pe(e) ? Qr({ "%": e["y%"] }, e) : {
        "%": e
      }, g = Ot(o, b);
      s = _a, u = [0, g, 0];
    } else if (i === "translateZ") {
      var m = parseFloat(o);
      s = _a, u = [0, 0, m];
    } else if (i === "scale" || i === "scale3d") {
      var x = ur(o).map(function(A) {
        return parseFloat(A);
      }), C = x[0], w = x[1], M = w === void 0 ? C : w, S = x[2], E = S === void 0 ? 1 : S;
      s = $n, u = [C, M, E];
    } else if (i === "scaleX") {
      var C = parseFloat(o);
      s = $n, u = [C, 1, 1];
    } else if (i === "scaleY") {
      var M = parseFloat(o);
      s = $n, u = [1, M, 1];
    } else if (i === "scaleZ") {
      var E = parseFloat(o);
      s = $n, u = [1, 1, E];
    } else if (i === "rotate" || i === "rotateZ" || i === "rotateX" || i === "rotateY") {
      var T = fn(o), R = T.unit, $ = T.value, _ = R === "rad" ? $ : $ * Math.PI / 180;
      i === "rotate" || i === "rotateZ" ? (l = "rotateZ", s = bc) : i === "rotateX" ? s = mc : i === "rotateY" && (s = yc), u = _;
    } else if (i === "matrix3d")
      s = $o, u = ur(o).map(function(A) {
        return parseFloat(A);
      });
    else if (i === "matrix") {
      var B = ur(o).map(function(A) {
        return parseFloat(A);
      });
      s = $o, u = [
        B[0],
        B[1],
        0,
        0,
        B[2],
        B[3],
        0,
        0,
        0,
        0,
        1,
        0,
        B[4],
        B[5],
        0,
        1
      ];
    } else
      l = "";
    return {
      name: i,
      functionName: l,
      value: o,
      matrixFunction: s,
      functionValue: u
    };
  });
}
var Qa = function(t, e) {
  return Qa = Object.setPrototypeOf || {
    __proto__: []
  } instanceof Array && function(r, n) {
    r.__proto__ = n;
  } || function(r, n) {
    for (var a in n) n.hasOwnProperty(a) && (r[a] = n[a]);
  }, Qa(t, e);
};
function wc(t, e) {
  Qa(t, e);
  function r() {
    this.constructor = t;
  }
  t.prototype = e === null ? Object.create(e) : (r.prototype = e.prototype, new r());
}
var ll = typeof Map == "function" ? void 0 : /* @__PURE__ */ (function() {
  var t = 0;
  return function(e) {
    return e.__DIFF_KEY__ || (e.__DIFF_KEY__ = ++t);
  };
})(), ul = /* @__PURE__ */ (function(t) {
  wc(e, t);
  function e(r) {
    return r === void 0 && (r = []), t.call(this, r, ll) || this;
  }
  return e;
})(Fd);
function Sc(t, e) {
  return vn(t, e, ll);
}
var ti = function() {
  return ti = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, ti.apply(this, arguments);
};
function Dc() {
  for (var t = 0, e = 0, r = arguments.length; e < r; e++) t += arguments[e].length;
  for (var n = Array(t), a = 0, e = 0; e < r; e++) for (var i = arguments[e], o = 0, s = i.length; o < s; o++, a++) n[a] = i[o];
  return n;
}
var ca = /* @__PURE__ */ (function() {
  function t() {
    this._events = {};
  }
  var e = t.prototype;
  return e.on = function(r, n) {
    if (Pe(r))
      for (var a in r)
        this.on(a, r[a]);
    else
      this._addEvent(r, n, {});
    return this;
  }, e.off = function(r, n) {
    if (!r)
      this._events = {};
    else if (Pe(r))
      for (var a in r)
        this.off(a);
    else if (!n)
      this._events[r] = [];
    else {
      var i = this._events[r];
      if (i) {
        var o = Fe(i, function(s) {
          return s.listener === n;
        });
        o > -1 && i.splice(o, 1);
      }
    }
    return this;
  }, e.once = function(r, n) {
    var a = this;
    return n && this._addEvent(r, n, {
      once: !0
    }), new Promise(function(i) {
      a._addEvent(r, i, {
        once: !0
      });
    });
  }, e.emit = function(r, n) {
    var a = this;
    n === void 0 && (n = {});
    var i = this._events[r];
    if (!r || !i)
      return !0;
    var o = !1;
    return n.eventType = r, n.stop = function() {
      o = !0;
    }, n.currentTarget = this, Dc(i).forEach(function(s) {
      s.listener(n), s.once && a.off(r, s.listener);
    }), !o;
  }, e.trigger = function(r, n) {
    return n === void 0 && (n = {}), this.emit(r, n);
  }, e._addEvent = function(r, n, a) {
    var i = this._events;
    i[r] = i[r] || [];
    var o = i[r];
    o.push(ti({
      listener: n
    }, a));
  }, t;
})();
var ei = function(t, e) {
  return ei = Object.setPrototypeOf || {
    __proto__: []
  } instanceof Array && function(r, n) {
    r.__proto__ = n;
  } || function(r, n) {
    for (var a in n) n.hasOwnProperty(a) && (r[a] = n[a]);
  }, ei(t, e);
};
function Ec(t, e) {
  ei(t, e);
  function r() {
    this.constructor = t;
  }
  t.prototype = e === null ? Object.create(e) : (r.prototype = e.prototype, new r());
}
var Cr = function() {
  return Cr = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, Cr.apply(this, arguments);
};
function Pc(t) {
  var e = t.container;
  return e === document.body ? [e.scrollLeft || document.documentElement.scrollLeft, e.scrollTop || document.documentElement.scrollTop] : [e.scrollLeft, e.scrollTop];
}
function Io(t, e) {
  return t.addEventListener("scroll", e), function() {
    t.removeEventListener("scroll", e);
  };
}
function In(t) {
  if (t) {
    if (ue(t))
      return document.querySelector(t);
  } else return null;
  if (wi(t))
    return t();
  if (t instanceof Element)
    return t;
  if ("current" in t)
    return t.current;
  if ("value" in t)
    return t.value;
}
var Mc = /* @__PURE__ */ (function(t) {
  Ec(e, t);
  function e() {
    var n = t !== null && t.apply(this, arguments) || this;
    return n._startRect = null, n._startPos = [], n._prevTime = 0, n._timer = 0, n._prevScrollPos = [0, 0], n._isWait = !1, n._flag = !1, n._currentOptions = null, n._lock = !1, n._unregister = null, n._onScroll = function() {
      var a = n._currentOptions;
      n._lock || !a || n.emit("scrollDrag", {
        next: function(i) {
          n.checkScroll({
            container: a.container,
            inputEvent: i
          });
        }
      });
    }, n;
  }
  var r = e.prototype;
  return r.dragStart = function(n, a) {
    var i = In(a.container);
    if (!i) {
      this._flag = !1;
      return;
    }
    var o = 0, s = 0, l = 0, u = 0;
    if (i === document.body)
      l = window.innerWidth, u = window.innerHeight;
    else {
      var d = i.getBoundingClientRect();
      o = d.top, s = d.left, l = d.width, u = d.height;
    }
    this._flag = !0, this._startPos = [n.clientX, n.clientY], this._startRect = {
      top: o,
      left: s,
      width: l,
      height: u
    }, this._prevScrollPos = this._getScrollPosition([0, 0], a), this._currentOptions = a, this._registerScrollEvent(a);
  }, r.drag = function(n, a) {
    if (clearTimeout(this._timer), !!this._flag) {
      var i = n.clientX, o = n.clientY, s = a.threshold, l = s === void 0 ? 0 : s, u = this, d = u._startRect, f = u._startPos;
      this._currentOptions = a;
      var c = [0, 0];
      return d.top > o - l ? (f[1] > d.top || o < f[1]) && (c[1] = -1) : d.top + d.height < o + l && (f[1] < d.top + d.height || o > f[1]) && (c[1] = 1), d.left > i - l ? (f[0] > d.left || i < f[0]) && (c[0] = -1) : d.left + d.width < i + l && (f[0] < d.left + d.width || i > f[0]) && (c[0] = 1), !c[0] && !c[1] ? !1 : this._continueDrag(Cr(Cr({}, a), {
        direction: c,
        inputEvent: n,
        isDrag: !0
      }));
    }
  }, r.checkScroll = function(n) {
    var a = this;
    if (this._isWait)
      return !1;
    var i = n.prevScrollPos, o = i === void 0 ? this._prevScrollPos : i, s = n.direction, l = n.throttleTime, u = l === void 0 ? 0 : l, d = n.inputEvent, f = n.isDrag, c = this._getScrollPosition(s || [0, 0], n), v = c[0] - o[0], g = c[1] - o[1], h = s || [v ? Math.abs(v) / v : 0, g ? Math.abs(g) / g : 0];
    return this._prevScrollPos = c, this._lock = !1, !v && !g ? !1 : (this.emit("move", {
      offsetX: h[0] ? v : 0,
      offsetY: h[1] ? g : 0,
      inputEvent: d
    }), u && f && (clearTimeout(this._timer), this._timer = window.setTimeout(function() {
      a._continueDrag(n);
    }, u)), !0);
  }, r.dragEnd = function() {
    this._flag = !1, this._lock = !1, clearTimeout(this._timer), this._unregisterScrollEvent();
  }, r._getScrollPosition = function(n, a) {
    var i = a.container, o = a.getScrollPosition, s = o === void 0 ? Pc : o;
    return s({
      container: In(i),
      direction: n
    });
  }, r._continueDrag = function(n) {
    var a = this, i, o = n.container, s = n.direction, l = n.throttleTime, u = n.useScroll, d = n.isDrag, f = n.inputEvent;
    if (!(!this._flag || d && this._isWait)) {
      var c = on(), v = Math.max(l + this._prevTime - c, 0);
      if (v > 0)
        return clearTimeout(this._timer), this._timer = window.setTimeout(function() {
          a._continueDrag(n);
        }, v), !1;
      this._prevTime = c;
      var g = this._getScrollPosition(s, n);
      this._prevScrollPos = g, d && (this._isWait = !0), u || (this._lock = !0);
      var h = {
        container: In(o),
        direction: s,
        inputEvent: f
      };
      return (i = n.requestScroll) === null || i === void 0 || i.call(n, h), this.emit("scroll", h), this._isWait = !1, u || this.checkScroll(Cr(Cr({}, n), {
        prevScrollPos: g,
        direction: s,
        inputEvent: f
      }));
    }
  }, r._registerScrollEvent = function(n) {
    this._unregisterScrollEvent();
    var a = n.checkScrollEvent;
    if (a) {
      var i = a === !0 ? Io : a, o = In(n.container);
      a === !0 && (o === document.body || o === document.documentElement) ? this._unregister = Io(window, this._onScroll) : this._unregister = i(o, this._onScroll);
    }
  }, r._unregisterScrollEvent = function() {
    var n;
    (n = this._unregister) === null || n === void 0 || n.call(this), this._unregister = null;
  }, e;
})(ca);
function Tc() {
  for (var t = 0, e = 0, r = arguments.length; e < r; e++) t += arguments[e].length;
  for (var n = Array(t), a = 0, e = 0; e < r; e++) for (var i = arguments[e], o = 0, s = i.length; o < s; o++, a++) n[a] = i[o];
  return n;
}
function se(t) {
  return Ct(t, Yt);
}
function kc(t, e) {
  return t.every(function(r, n) {
    return se(r - e[n]) === 0;
  });
}
function Rc(t, e) {
  return !se(t[0] - e[0]) && !se(t[1] - e[1]);
}
function dl(t) {
  return t.length < 3 ? 0 : Math.abs(Id(t.map(function(e, r) {
    var n = t[r + 1] || t[0];
    return e[0] * n[1] - n[0] * e[1];
  }))) / 2;
}
function Oo(t, e) {
  var r = e.width, n = e.height, a = e.left, i = e.top, o = fr(t), s = o.minX, l = o.minY, u = o.maxX, d = o.maxY, f = r / (u - s), c = n / (d - l);
  return t.map(function(v) {
    return [a + (v[0] - s) * f, i + (v[1] - l) * c];
  });
}
function fr(t) {
  var e = t.map(function(n) {
    return n[0];
  }), r = t.map(function(n) {
    return n[1];
  });
  return {
    minX: Math.min.apply(Math, e),
    minY: Math.min.apply(Math, r),
    maxX: Math.max.apply(Math, e),
    maxY: Math.max.apply(Math, r)
  };
}
function ri(t, e, r) {
  var n = t[0], a = t[1], i = fr(e), o = i.minX, s = i.maxX, l = [[o, a], [s, a]], u = Jn(l[0], l[1]), d = ni(e), f = [];
  if (d.forEach(function(g) {
    var h = Jn(g[0], g[1]), m = g[0];
    if (kc(u, h))
      f.push({
        pos: t,
        line: g,
        type: "line"
      });
    else {
      var b = cl(Ai(u, h), [l, g]);
      b.forEach(function(x) {
        g.some(function(C) {
          return Rc(C, x);
        }) ? f.push({
          pos: x,
          line: g,
          type: "point"
        }) : se(m[1] - a) !== 0 && f.push({
          pos: x,
          line: g,
          type: "intersection"
        });
      });
    }
  }), de(f, function(g) {
    return g[0] === n;
  }))
    return !0;
  var c = 0, v = {};
  return f.forEach(function(g) {
    var h = g.pos, m = g.type, b = g.line;
    if (!(h[0] > n))
      if (m === "intersection")
        ++c;
      else {
        if (m === "line")
          return;
        if (m === "point") {
          var x = de(b, function(M) {
            return M[1] !== a;
          }), C = v[h[0]], w = x[1] > a ? 1 : -1;
          C ? C !== w && ++c : v[h[0]] = w;
        }
      }
  }), c % 2 === 1;
}
function Jn(t, e) {
  var r = t[0], n = t[1], a = e[0], i = e[1], o = a - r, s = i - n;
  Math.abs(o) < Yt && (o = 0), Math.abs(s) < Yt && (s = 0);
  var l = 0, u = 0, d = 0;
  return o ? s ? (l = -s / o, u = 1, d = -l * r - n) : (u = 1, d = -n) : s && (l = -1, d = r), [l, u, d];
}
function Ai(t, e) {
  var r = t[0], n = t[1], a = t[2], i = e[0], o = e[1], s = e[2], l = r === 0 && i === 0, u = n === 0 && o === 0, d = [];
  if (l && u)
    return [];
  if (l) {
    var f = -a / n, c = -s / o;
    return f !== c ? [] : [[-1 / 0, f], [1 / 0, f]];
  } else if (u) {
    var v = -a / r, g = -s / i;
    return v !== g ? [] : [[v, -1 / 0], [v, 1 / 0]];
  } else if (r === 0) {
    var h = -a / n, m = -(o * h + s) / i;
    d = [[m, h]];
  } else if (i === 0) {
    var h = -s / o, m = -(n * h + a) / r;
    d = [[m, h]];
  } else if (n === 0) {
    var m = -a / r, h = -(i * m + s) / o;
    d = [[m, h]];
  } else if (o === 0) {
    var m = -s / i, h = -(r * m + a) / n;
    d = [[m, h]];
  } else {
    var m = (n * s - o * a) / (o * r - n * i), h = -(r * m + a) / n;
    d = [[m, h]];
  }
  return d.map(function(b) {
    return [b[0], b[1]];
  });
}
function cl(t, e) {
  var r = e.map(function(f) {
    return [0, 1].map(function(c) {
      return [Math.min(f[0][c], f[1][c]), Math.max(f[0][c], f[1][c])];
    });
  }), n = [];
  if (t.length === 2) {
    var a = t[0], i = a[0], o = a[1];
    if (se(i - t[1][0])) {
      if (!se(o - t[1][1])) {
        var u = Math.max.apply(Math, r.map(function(f) {
          return f[0][0];
        })), d = Math.min.apply(Math, r.map(function(f) {
          return f[0][1];
        }));
        if (se(u - d) > 0)
          return [];
        n = [[u, o], [d, o]];
      }
    } else {
      var s = Math.max.apply(Math, r.map(function(f) {
        return f[1][0];
      })), l = Math.min.apply(Math, r.map(function(f) {
        return f[1][1];
      }));
      if (se(s - l) > 0)
        return [];
      n = [[i, s], [i, l]];
    }
  }
  return n.length || (n = t.filter(function(f) {
    var c = f[0], v = f[1];
    return r.every(function(g) {
      return 0 <= se(c - g[0][0]) && 0 <= se(g[0][1] - c) && 0 <= se(v - g[1][0]) && 0 <= se(g[1][1] - v);
    });
  })), n.map(function(f) {
    return [se(f[0]), se(f[1])];
  });
}
function ni(t) {
  return Tc(t.slice(1), [t[0]]).map(function(e, r) {
    return [t[r], e];
  });
}
function $c(t, e) {
  var r = t.slice(), n = e.slice();
  So(r) === -1 && r.reverse(), So(n) === -1 && n.reverse();
  var a = ni(r), i = ni(n), o = a.map(function(d) {
    return Jn(d[0], d[1]);
  }), s = i.map(function(d) {
    return Jn(d[0], d[1]);
  }), l = [];
  o.forEach(function(d, f) {
    var c = a[f], v = [];
    s.forEach(function(g, h) {
      var m = Ai(d, g), b = cl(m, [c, i[h]]);
      v.push.apply(v, b.map(function(x) {
        return {
          index1: f,
          index2: h,
          pos: x,
          type: "intersection"
        };
      }));
    }), v.sort(function(g, h) {
      return Ne(c[0], g.pos) - Ne(c[0], h.pos);
    }), l.push.apply(l, v), ri(c[1], n) && l.push({
      index1: f,
      index2: -1,
      pos: c[1],
      type: "inside"
    });
  }), i.forEach(function(d, f) {
    if (ri(d[1], r)) {
      var c = !1, v = Fe(l, function(g) {
        var h = g.index2;
        return h === f ? (c = !0, !1) : !!c;
      });
      v === -1 && (c = !1, v = Fe(l, function(g) {
        var h = g.index1, m = g.index2;
        return h === -1 && m + 1 === f ? (c = !0, !1) : !!c;
      })), v === -1 ? l.push({
        index1: -1,
        index2: f,
        pos: d[1],
        type: "inside"
      }) : l.splice(v, 0, {
        index1: -1,
        index2: f,
        pos: d[1],
        type: "inside"
      });
    }
  });
  var u = {};
  return l.filter(function(d) {
    var f = d.pos, c = f[0] + "x" + f[1];
    return u[c] ? !1 : (u[c] = !0, !0);
  });
}
function Ic(t, e) {
  var r = $c(t, e);
  return r.map(function(n) {
    var a = n.pos;
    return a;
  });
}
function Oc(t, e) {
  var r = Ic(t, e);
  return dl(r);
}
var ai = function(t, e) {
  return ai = Object.setPrototypeOf || { __proto__: [] } instanceof Array && function(r, n) {
    r.__proto__ = n;
  } || function(r, n) {
    for (var a in n) n.hasOwnProperty(a) && (r[a] = n[a]);
  }, ai(t, e);
};
function Ac(t, e) {
  ai(t, e);
  function r() {
    this.constructor = t;
  }
  t.prototype = e === null ? Object.create(e) : (r.prototype = e.prototype, new r());
}
var Wt = function() {
  return Wt = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, Wt.apply(this, arguments);
};
function _c(t, e) {
  var r = e[0] - t[0], n = e[1] - t[1], a = Math.atan2(n, r);
  return a >= 0 ? a : a + Math.PI * 2;
}
function Ba(t) {
  return _c([
    t[0].clientX,
    t[0].clientY
  ], [
    t[1].clientX,
    t[1].clientY
  ]) / Math.PI * 180;
}
function Bc(t) {
  return t.touches && t.touches.length >= 2;
}
function On(t) {
  return t ? t.touches ? Gc(t.touches) : [fl(t)] : [];
}
function zc(t) {
  return t && (t.type.indexOf("mouse") > -1 || "button" in t);
}
function Ao(t, e, r) {
  var n = r.length, a = tn(t, n), i = a.clientX, o = a.clientY, s = a.originalClientX, l = a.originalClientY, u = tn(e, n), d = u.clientX, f = u.clientY, c = tn(r, n), v = c.clientX, g = c.clientY, h = i - d, m = o - f, b = i - v, x = o - g;
  return {
    clientX: s,
    clientY: l,
    deltaX: h,
    deltaY: m,
    distX: b,
    distY: x
  };
}
function za(t) {
  return Math.sqrt(Math.pow(t[0].clientX - t[1].clientX, 2) + Math.pow(t[0].clientY - t[1].clientY, 2));
}
function Gc(t) {
  for (var e = Math.min(t.length, 2), r = [], n = 0; n < e; ++n)
    r.push(fl(t[n]));
  return r;
}
function fl(t) {
  return {
    clientX: t.clientX,
    clientY: t.clientY
  };
}
function tn(t, e) {
  e === void 0 && (e = t.length);
  for (var r = {
    clientX: 0,
    clientY: 0,
    originalClientX: 0,
    originalClientY: 0
  }, n = Math.min(t.length, e), a = 0; a < n; ++a) {
    var i = t[a];
    r.originalClientX += "originalClientX" in i ? i.originalClientX : i.clientX, r.originalClientY += "originalClientY" in i ? i.originalClientY : i.clientY, r.clientX += i.clientX, r.clientY += i.clientY;
  }
  return e ? {
    clientX: r.clientX / e,
    clientY: r.clientY / e,
    originalClientX: r.originalClientX / e,
    originalClientY: r.originalClientY / e
  } : r;
}
var Ga = /* @__PURE__ */ (function() {
  function t(e) {
    this.prevClients = [], this.startClients = [], this.movement = 0, this.length = 0, this.startClients = e, this.prevClients = e, this.length = e.length;
  }
  return t.prototype.getAngle = function(e) {
    return e === void 0 && (e = this.prevClients), Ba(e);
  }, t.prototype.getRotation = function(e) {
    return e === void 0 && (e = this.prevClients), Ba(e) - Ba(this.startClients);
  }, t.prototype.getPosition = function(e, r) {
    e === void 0 && (e = this.prevClients);
    var n = Ao(e || this.prevClients, this.prevClients, this.startClients), a = n.deltaX, i = n.deltaY;
    return this.movement += Math.sqrt(a * a + i * i), this.prevClients = e, n;
  }, t.prototype.getPositions = function(e) {
    e === void 0 && (e = this.prevClients);
    for (var r = this.prevClients, n = this.startClients, a = Math.min(this.length, r.length), i = [], o = 0; o < a; ++o)
      i[o] = Ao([e[o]], [r[o]], [n[o]]);
    return i;
  }, t.prototype.getMovement = function(e) {
    var r = this.movement;
    if (!e)
      return r;
    var n = tn(e, this.length), a = tn(this.prevClients, this.length), i = n.clientX - a.clientX, o = n.clientY - a.clientY;
    return Math.sqrt(i * i + o * o) + r;
  }, t.prototype.getDistance = function(e) {
    return e === void 0 && (e = this.prevClients), za(e);
  }, t.prototype.getScale = function(e) {
    return e === void 0 && (e = this.prevClients), za(e) / za(this.startClients);
  }, t.prototype.move = function(e, r) {
    this.startClients.forEach(function(n) {
      n.clientX -= e, n.clientY -= r;
    }), this.prevClients.forEach(function(n) {
      n.clientX -= e, n.clientY -= r;
    });
  }, t;
})(), _o = ["textarea", "input"], Nc = /* @__PURE__ */ (function(t) {
  Ac(e, t);
  function e(r, n) {
    n === void 0 && (n = {});
    var a = t.call(this) || this;
    a.options = {}, a.flag = !1, a.pinchFlag = !1, a.data = {}, a.isDrag = !1, a.isPinch = !1, a.clientStores = [], a.targets = [], a.prevTime = 0, a.doubleFlag = !1, a._useMouse = !1, a._useTouch = !1, a._useDrag = !1, a._dragFlag = !1, a._isTrusted = !1, a._isMouseEvent = !1, a._isSecondaryButton = !1, a._preventMouseEvent = !1, a._prevInputEvent = null, a._isDragAPI = !1, a._isIdle = !0, a._preventMouseEventId = 0, a._window = window, a.onDragStart = function(c, v) {
      if (v === void 0 && (v = !0), !(!a.flag && c.cancelable === !1)) {
        var g = c.type.indexOf("drag") >= -1;
        if (!(a.flag && g)) {
          a._isDragAPI = !0;
          var h = a.options, m = h.container, b = h.pinchOutside, x = h.preventWheelClick, C = h.preventRightClick, w = h.preventDefault, M = h.checkInput, S = h.dragFocusedInput, E = h.preventClickEventOnDragStart, T = h.preventClickEventOnDrag, R = h.preventClickEventByCondition, $ = a._useTouch, _ = !a.flag;
          if (a._isSecondaryButton = c.which === 3 || c.button === 2, x && (c.which === 2 || c.button === 1) || C && (c.which === 3 || c.button === 2))
            return a.stop(), !1;
          if (_) {
            var B = a._window.document.activeElement, A = c.target;
            if (A) {
              var G = A.tagName.toLowerCase(), N = _o.indexOf(G) > -1, W = A.isContentEditable;
              if (N || W) {
                if (M || !S && B === A)
                  return !1;
                if (B && (B === A || W && B.isContentEditable && B.contains(A)))
                  if (S)
                    A.blur();
                  else
                    return !1;
              } else if ((w || c.type === "touchstart") && B) {
                var X = B.tagName.toLowerCase();
                (B.isContentEditable || _o.indexOf(X) > -1) && B.blur();
              }
              (E || T || R) && te(a._window, "click", a._onClick, !0);
            }
            a.clientStores = [new Ga(On(c))], a._isIdle = !1, a.flag = !0, a.isDrag = !1, a._isTrusted = v, a._dragFlag = !0, a._prevInputEvent = c, a.data = {}, a.doubleFlag = on() - a.prevTime < 200, a._isMouseEvent = zc(c), !a._isMouseEvent && a._preventMouseEvent && a._allowMouseEvent();
            var V = a._preventMouseEvent || a.emit("dragStart", Wt(Wt({ data: a.data, datas: a.data, inputEvent: c, isMouseEvent: a._isMouseEvent, isSecondaryButton: a._isSecondaryButton, isTrusted: v, isDouble: a.doubleFlag }, a.getCurrentStore().getPosition()), { preventDefault: function() {
              c.preventDefault();
            }, preventDrag: function() {
              a._dragFlag = !1;
            } }));
            V === !1 && a.stop(), a._isMouseEvent && a.flag && w && c.preventDefault();
          }
          if (!a.flag)
            return !1;
          var j = 0;
          if (_ ? (a._attchDragEvent(), $ && b && (j = setTimeout(function() {
            te(m, "touchstart", a.onDragStart, {
              passive: !1
            });
          }))) : $ && b && qt(m, "touchstart", a.onDragStart), a.flag && Bc(c)) {
            if (clearTimeout(j), _ && c.touches.length !== c.changedTouches.length)
              return;
            a.pinchFlag || a.onPinchStart(c);
          }
        }
      }
    }, a.onDrag = function(c, v) {
      if (a.flag) {
        var g = a.options.preventDefault;
        !a._isMouseEvent && g && c.preventDefault(), a._prevInputEvent = c;
        var h = On(c), m = a.moveClients(h, c, !1);
        if (a._dragFlag) {
          if (a.pinchFlag || m.deltaX || m.deltaY) {
            var b = a._preventMouseEvent || a.emit("drag", Wt(Wt({}, m), { isScroll: !!v, inputEvent: c }));
            if (b === !1) {
              a.stop();
              return;
            }
          }
          a.pinchFlag && a.onPinch(c, h);
        }
        a.getCurrentStore().getPosition(h, !0);
      }
    }, a.onDragEnd = function(c) {
      if (a.flag) {
        var v = a.options, g = v.pinchOutside, h = v.container, m = v.preventClickEventOnDrag, b = v.preventClickEventOnDragStart, x = v.preventClickEventByCondition, C = a.isDrag;
        (m || b || x) && requestAnimationFrame(function() {
          a._allowClickEvent();
        }), !x && !b && m && !C && a._allowClickEvent(), a._useTouch && g && qt(h, "touchstart", a.onDragStart), a.pinchFlag && a.onPinchEnd(c);
        var w = c?.touches ? On(c) : [], M = w.length;
        M === 0 || !a.options.keepDragging ? a.flag = !1 : a._addStore(new Ga(w));
        var S = a._getPosition(), E = on(), T = !C && a.doubleFlag;
        a._prevInputEvent = null, a.prevTime = C || T ? 0 : E, a.flag || (a._dettachDragEvent(), a._preventMouseEvent || a.emit("dragEnd", Wt({ data: a.data, datas: a.data, isDouble: T, isDrag: C, isClick: !C, isMouseEvent: a._isMouseEvent, isSecondaryButton: a._isSecondaryButton, inputEvent: c, isTrusted: a._isTrusted }, S)), a.clientStores = [], a._isMouseEvent || (a._preventMouseEvent = !0, clearTimeout(a._preventMouseEventId), a._preventMouseEventId = setTimeout(function() {
          a._preventMouseEvent = !1;
        }, 200)), a._isIdle = !0);
      }
    }, a.onBlur = function() {
      a.onDragEnd();
    }, a._allowClickEvent = function() {
      qt(a._window, "click", a._onClick, !0);
    }, a._onClick = function(c) {
      a._allowClickEvent(), a._allowMouseEvent();
      var v = a.options.preventClickEventByCondition;
      v?.(c) || (c.stopPropagation(), c.preventDefault());
    }, a._onContextMenu = function(c) {
      var v = a.options;
      v.preventRightClick ? a.onDragEnd(c) : c.preventDefault();
    }, a._passCallback = function() {
    };
    var i = [].concat(r), o = i[0];
    a._window = Ns(o) ? o : Ue(o), a.options = Wt({ checkInput: !1, container: o && !("document" in o) ? Ue(o) : o, preventRightClick: !0, preventWheelClick: !0, preventClickEventOnDragStart: !1, preventClickEventOnDrag: !1, preventClickEventByCondition: null, preventDefault: !0, checkWindowBlur: !1, keepDragging: !1, pinchThreshold: 0, events: ["touch", "mouse"] }, n);
    var s = a.options, l = s.container, u = s.events, d = s.checkWindowBlur;
    if (a._useDrag = u.indexOf("drag") > -1, a._useTouch = u.indexOf("touch") > -1, a._useMouse = u.indexOf("mouse") > -1, a.targets = i, a._useDrag && i.forEach(function(c) {
      te(c, "dragstart", a.onDragStart);
    }), a._useMouse && (i.forEach(function(c) {
      te(c, "mousedown", a.onDragStart), te(c, "mousemove", a._passCallback);
    }), te(l, "contextmenu", a._onContextMenu)), d && te(Ue(), "blur", a.onBlur), a._useTouch) {
      var f = {
        passive: !1
      };
      i.forEach(function(c) {
        te(c, "touchstart", a.onDragStart, f), te(c, "touchmove", a._passCallback, f);
      });
    }
    return a;
  }
  return e.prototype.stop = function() {
    this.isDrag = !1, this.data = {}, this.clientStores = [], this.pinchFlag = !1, this.doubleFlag = !1, this.prevTime = 0, this.flag = !1, this._isIdle = !0, this._allowClickEvent(), this._dettachDragEvent(), this._isDragAPI = !1;
  }, e.prototype.getMovement = function(r) {
    return this.getCurrentStore().getMovement(r) + this.clientStores.slice(1).reduce(function(n, a) {
      return n + a.movement;
    }, 0);
  }, e.prototype.isDragging = function() {
    return this.isDrag;
  }, e.prototype.isIdle = function() {
    return this._isIdle;
  }, e.prototype.isFlag = function() {
    return this.flag;
  }, e.prototype.isPinchFlag = function() {
    return this.pinchFlag;
  }, e.prototype.isDoubleFlag = function() {
    return this.doubleFlag;
  }, e.prototype.isPinching = function() {
    return this.isPinch;
  }, e.prototype.scrollBy = function(r, n, a, i) {
    i === void 0 && (i = !0), this.flag && (this.clientStores[0].move(r, n), i && this.onDrag(a, !0));
  }, e.prototype.move = function(r, n) {
    var a = r[0], i = r[1], o = this.getCurrentStore(), s = o.prevClients;
    return this.moveClients(s.map(function(l) {
      var u = l.clientX, d = l.clientY;
      return {
        clientX: u + a,
        clientY: d + i,
        originalClientX: u,
        originalClientY: d
      };
    }), n, !0);
  }, e.prototype.triggerDragStart = function(r) {
    this.onDragStart(r, !1);
  }, e.prototype.setEventData = function(r) {
    var n = this.data;
    for (var a in r)
      n[a] = r[a];
    return this;
  }, e.prototype.setEventDatas = function(r) {
    return this.setEventData(r);
  }, e.prototype.getCurrentEvent = function(r) {
    return r === void 0 && (r = this._prevInputEvent), Wt(Wt({ data: this.data, datas: this.data }, this._getPosition()), { movement: this.getMovement(), isDrag: this.isDrag, isPinch: this.isPinch, isScroll: !1, inputEvent: r });
  }, e.prototype.getEventData = function() {
    return this.data;
  }, e.prototype.getEventDatas = function() {
    return this.data;
  }, e.prototype.unset = function() {
    var r = this, n = this.targets, a = this.options.container;
    this.off(), qt(this._window, "blur", this.onBlur), this._useDrag && n.forEach(function(i) {
      qt(i, "dragstart", r.onDragStart);
    }), this._useMouse && (n.forEach(function(i) {
      qt(i, "mousedown", r.onDragStart);
    }), qt(a, "contextmenu", this._onContextMenu)), this._useTouch && (n.forEach(function(i) {
      qt(i, "touchstart", r.onDragStart);
    }), qt(a, "touchstart", this.onDragStart)), this._prevInputEvent = null, this._allowClickEvent(), this._dettachDragEvent();
  }, e.prototype.onPinchStart = function(r) {
    var n = this, a = this.options.pinchThreshold;
    if (!(this.isDrag && this.getMovement() > a)) {
      var i = new Ga(On(r));
      this.pinchFlag = !0, this._addStore(i);
      var o = this.emit("pinchStart", Wt(Wt({ data: this.data, datas: this.data, angle: i.getAngle(), touches: this.getCurrentStore().getPositions() }, i.getPosition()), { inputEvent: r, isTrusted: this._isTrusted, preventDefault: function() {
        r.preventDefault();
      }, preventDrag: function() {
        n._dragFlag = !1;
      } }));
      o === !1 && (this.pinchFlag = !1);
    }
  }, e.prototype.onPinch = function(r, n) {
    if (!(!this.flag || !this.pinchFlag || n.length < 2)) {
      var a = this.getCurrentStore();
      this.isPinch = !0, this.emit("pinch", Wt(Wt({ data: this.data, datas: this.data, movement: this.getMovement(n), angle: a.getAngle(n), rotation: a.getRotation(n), touches: a.getPositions(n), scale: a.getScale(n), distance: a.getDistance(n) }, a.getPosition(n)), { inputEvent: r, isTrusted: this._isTrusted }));
    }
  }, e.prototype.onPinchEnd = function(r) {
    if (this.pinchFlag) {
      var n = this.isPinch;
      this.isPinch = !1, this.pinchFlag = !1;
      var a = this.getCurrentStore();
      this.emit("pinchEnd", Wt(Wt({ data: this.data, datas: this.data, isPinch: n, touches: a.getPositions() }, a.getPosition()), { inputEvent: r }));
    }
  }, e.prototype.getCurrentStore = function() {
    return this.clientStores[0];
  }, e.prototype.moveClients = function(r, n, a) {
    var i = this._getPosition(r, a), o = this.isDrag;
    (i.deltaX || i.deltaY) && (this.isDrag = !0);
    var s = !1;
    return !o && this.isDrag && (s = !0), Wt(Wt({ data: this.data, datas: this.data }, i), { movement: this.getMovement(r), isDrag: this.isDrag, isPinch: this.isPinch, isScroll: !1, isMouseEvent: this._isMouseEvent, isSecondaryButton: this._isSecondaryButton, inputEvent: n, isTrusted: this._isTrusted, isFirstDrag: s });
  }, e.prototype._addStore = function(r) {
    this.clientStores.splice(0, 0, r);
  }, e.prototype._getPosition = function(r, n) {
    var a = this.getCurrentStore(), i = a.getPosition(r, n), o = this.clientStores.slice(1).reduce(function(u, d) {
      var f = d.getPosition();
      return u.distX += f.distX, u.distY += f.distY, u;
    }, i), s = o.distX, l = o.distY;
    return Wt(Wt({}, i), { distX: s, distY: l });
  }, e.prototype._attchDragEvent = function() {
    var r = this._window, n = this.options.container, a = {
      passive: !1
    };
    this._isDragAPI && (te(n, "dragover", this.onDrag, a), te(r, "dragend", this.onDragEnd)), this._useMouse && (te(n, "mousemove", this.onDrag), te(r, "mouseup", this.onDragEnd)), this._useTouch && (te(n, "touchmove", this.onDrag, a), te(r, "touchend", this.onDragEnd, a), te(r, "touchcancel", this.onDragEnd, a));
  }, e.prototype._dettachDragEvent = function() {
    var r = this._window, n = this.options.container;
    this._isDragAPI && (qt(n, "dragover", this.onDrag), qt(r, "dragend", this.onDragEnd)), this._useMouse && (qt(n, "mousemove", this.onDrag), qt(r, "mouseup", this.onDragEnd)), this._useTouch && (qt(n, "touchstart", this.onDragStart), qt(n, "touchmove", this.onDrag), qt(r, "touchend", this.onDragEnd), qt(r, "touchcancel", this.onDragEnd));
  }, e.prototype._allowMouseEvent = function() {
    this._preventMouseEvent = !1, clearTimeout(this._preventMouseEventId);
  }, e;
})(ca);
function Lc(t) {
  for (var e = 5381, r = t.length; r; )
    e = e * 33 ^ t.charCodeAt(--r);
  return e >>> 0;
}
var Fc = Lc;
function Hc(t) {
  return Fc(t).toString(36);
}
function Vc(t) {
  if (t && t.getRootNode) {
    var e = t.getRootNode();
    if (e.nodeType === 11)
      return e;
  }
}
function Wc(t, e, r) {
  return r.original ? e : e.replace(/([^};{\s}][^};{]*|^\s*){/mg, function(n, a) {
    var i = a.trim();
    return (i ? ur(i) : [""]).map(function(o) {
      var s = o.trim();
      return s.indexOf("@") === 0 ? s : s.indexOf(":global") > -1 ? s.replace(/\:global/g, "") : s.indexOf(":host") > -1 ? "".concat(s.replace(/\:host/g, ".".concat(t))) : s ? ".".concat(t, " ").concat(s) : ".".concat(t);
    }).join(", ") + " {";
  });
}
function Yc(t, e, r, n, a) {
  var i = Br(n), o = i.createElement("style");
  return o.setAttribute("type", "text/css"), o.setAttribute("data-styled-id", t), o.setAttribute("data-styled-count", "1"), r.nonce && o.setAttribute("nonce", r.nonce), o.innerHTML = Wc(t, e, r), (a || i.head || i.body).appendChild(o), o;
}
function Xc(t) {
  var e = "rCS" + Hc(t);
  return {
    className: e,
    inject: function(r, n) {
      n === void 0 && (n = {});
      var a = Vc(r), i = (a || r.ownerDocument || document).querySelector('style[data-styled-id="'.concat(e, '"]'));
      if (!i)
        i = Yc(e, t, n, r, a);
      else {
        var o = parseFloat(i.getAttribute("data-styled-count")) || 0;
        i.setAttribute("data-styled-count", "".concat(o + 1));
      }
      return {
        destroy: function() {
          var s, l = parseFloat(i.getAttribute("data-styled-count")) || 0;
          l <= 1 ? (i.remove ? i.remove() : (s = i.parentNode) === null || s === void 0 || s.removeChild(i), i = null) : i.setAttribute("data-styled-count", "".concat(l - 1));
        }
      };
    }
  };
}
var ii = function() {
  return ii = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, ii.apply(this, arguments);
};
function jc(t, e) {
  var r = {};
  for (var n in t) Object.prototype.hasOwnProperty.call(t, n) && e.indexOf(n) < 0 && (r[n] = t[n]);
  if (t != null && typeof Object.getOwnPropertySymbols == "function") for (var a = 0, n = Object.getOwnPropertySymbols(t); a < n.length; a++)
    e.indexOf(n[a]) < 0 && Object.prototype.propertyIsEnumerable.call(t, n[a]) && (r[n[a]] = t[n[a]]);
  return r;
}
function vl(t, e) {
  var r = Xc(e), n = r.className;
  return Yd(function(a, i) {
    var o = a.className, s = o === void 0 ? "" : o;
    a.cspNonce;
    var l = jc(a, ["className", "cspNonce"]), u = ac();
    return ic(i, function() {
      return u.current;
    }, []), Ks(function() {
      var d = r.inject(u.current, {
        nonce: a.cspNonce
      });
      return function() {
        d.destroy();
      };
    }, []), De(t, ii({
      ref: u,
      "data-styled-id": n,
      className: "".concat(s, " ").concat(n)
    }, l));
  });
}
var oi = function(t, e) {
  return oi = Object.setPrototypeOf || { __proto__: [] } instanceof Array && function(r, n) {
    r.__proto__ = n;
  } || function(r, n) {
    for (var a in n) Object.prototype.hasOwnProperty.call(n, a) && (r[a] = n[a]);
  }, oi(t, e);
};
function yn(t, e) {
  if (typeof e != "function" && e !== null)
    throw new TypeError("Class extends value " + String(e) + " is not a constructor or null");
  oi(t, e);
  function r() {
    this.constructor = t;
  }
  t.prototype = e === null ? Object.create(e) : (r.prototype = e.prototype, new r());
}
var I = function() {
  return I = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, I.apply(this, arguments);
};
function qc(t, e) {
  var r = {};
  for (var n in t) Object.prototype.hasOwnProperty.call(t, n) && e.indexOf(n) < 0 && (r[n] = t[n]);
  if (t != null && typeof Object.getOwnPropertySymbols == "function")
    for (var a = 0, n = Object.getOwnPropertySymbols(t); a < n.length; a++)
      e.indexOf(n[a]) < 0 && Object.prototype.propertyIsEnumerable.call(t, n[a]) && (r[n[a]] = t[n[a]]);
  return r;
}
function Uc(t, e, r, n) {
  var a = arguments.length, i = a < 3 ? e : n, o;
  if (typeof Reflect == "object" && typeof Reflect.decorate == "function") i = Reflect.decorate(t, e, r, n);
  else for (var s = t.length - 1; s >= 0; s--) (o = t[s]) && (i = (a < 3 ? o(i) : a > 3 ? o(e, r, i) : o(e, r)) || i);
  return a > 3 && i && Object.defineProperty(e, r, i), i;
}
function Kc(t) {
  var e = typeof Symbol == "function" && Symbol.iterator, r = e && t[e], n = 0;
  if (r) return r.call(t);
  if (t && typeof t.length == "number") return {
    next: function() {
      return t && n >= t.length && (t = void 0), { value: t && t[n++], done: !t };
    }
  };
  throw new TypeError(e ? "Object is not iterable." : "Symbol.iterator is not defined.");
}
function O(t, e) {
  var r = typeof Symbol == "function" && t[Symbol.iterator];
  if (!r) return t;
  var n = r.call(t), a, i = [], o;
  try {
    for (; (e === void 0 || e-- > 0) && !(a = n.next()).done; ) i.push(a.value);
  } catch (s) {
    o = { error: s };
  } finally {
    try {
      a && !a.done && (r = n.return) && r.call(n);
    } finally {
      if (o) throw o.error;
    }
  }
  return i;
}
function K(t, e, r) {
  if (arguments.length === 2) for (var n = 0, a = e.length, i; n < a; n++)
    (i || !(n in e)) && (i || (i = Array.prototype.slice.call(e, 0, n)), i[n] = e[n]);
  return t.concat(i || Array.prototype.slice.call(e));
}
function bn(t, e) {
  return I({ events: [], props: [], name: t }, e);
}
var Zc = ["n", "w", "s", "e"], _i = ["n", "w", "s", "e", "nw", "ne", "sw", "se"];
function Jc(t, e) {
  return 'data:image/svg+xml;utf8,<svg xmlns="http://www.w3.org/2000/svg" width="'.concat(32 * t, 'px" height="').concat(32 * t, 'px" viewBox="0 0 32 32" ><path d="M 16,5 L 12,10 L 14.5,10 L 14.5,22 L 12,22 L 16,27 L 20,22 L 17.5,22 L 17.5,10 L 20, 10 L 16,5 Z" stroke-linejoin="round" stroke-width="1.2" fill="black" stroke="white" style="transform:rotate(').concat(e, 'deg);transform-origin: 16px 16px"></path></svg>');
}
function Qc(t) {
  var e = Jc(1, t), r = Math.round(t / 45) * 45 % 180, n = "ns-resize";
  return r === 135 ? n = "nwse-resize" : r === 45 ? n = "nesw-resize" : r === 90 && (n = "ew-resize"), "cursor:".concat(n, ";cursor: url('").concat(e, "') 16 16, ").concat(n, ";");
}
var Gr = dc(), pl = Gr.browser.webkit, gl = pl && (function() {
  var t = typeof window > "u" ? { userAgent: "" } : window.navigator, e = /applewebkit\/([^\s]+)/g.exec(t.userAgent.toLowerCase());
  return e ? parseFloat(e[1]) < 605 : !1;
})(), hl = Gr.browser.name, ml = parseInt(Gr.browser.version, 10), tf = hl === "chrome", ef = Gr.browser.chromium, rf = parseInt(Gr.browser.chromiumVersion, 10) || 0, nf = tf && ml >= 109 || ef && rf >= 109, af = hl === "firefox", of = parseInt(Gr.browser.webkitVersion, 10) >= 612 || ml >= 15, Bi = "moveable-", sf = _i.map(function(t) {
  var e = "", r = "", n = "center", a = "center", i = "calc(var(--moveable-control-padding, 20) * -1px)";
  return t.indexOf("n") > -1 && (e = "top: ".concat(i, ";"), a = "bottom"), t.indexOf("s") > -1 && (e = "top: 0px;", a = "top"), t.indexOf("w") > -1 && (r = "left: ".concat(i, ";"), n = "right"), t.indexOf("e") > -1 && (r = "left: 0px;", n = "left"), '.around-control[data-direction*="'.concat(t, `"] {
        `).concat(r).concat(e, `
        transform-origin: `).concat(n, " ").concat(a, `;
    }`);
}).join(`
`), lf = `
{
position: absolute;
width: 1px;
height: 1px;
left: 0;
top: 0;
z-index: 3000;
--moveable-color: #4af;
--zoom: 1;
--zoompx: 1px;
--moveable-line-padding: 0;
--moveable-control-padding: 0;
will-change: transform;
outline: 1px solid transparent;
}
.control-box {
z-index: 0;
}
.line, .control {
position: absolute;
left: 0;
top: 0;
will-change: transform;
}
.control {
width: 14px;
height: 14px;
border-radius: 50%;
border: 2px solid #fff;
box-sizing: border-box;
background: #4af;
background: var(--moveable-color);
margin-top: -7px;
margin-left: -7px;
border: 2px solid #fff;
z-index: 10;
}
.around-control {
position: absolute;
will-change: transform;
width: calc(var(--moveable-control-padding, 20) * 1px);
height: calc(var(--moveable-control-padding, 20) * 1px);
left: calc(var(--moveable-control-padding, 20) * -0.5px);
top: calc(var(--moveable-control-padding, 20) * -0.5px);
box-sizing: border-box;
background: transparent;
z-index: 8;
cursor: alias;
transform-origin: center center;
}
`.concat(sf, `
.padding {
position: absolute;
top: 0px;
left: 0px;
width: 100px;
height: 100px;
transform-origin: 0 0;
}
.line {
width: 1px;
height: 1px;
background: #4af;
background: var(--moveable-color);
transform-origin: 0px 50%;
}
.line.edge {
z-index: 1;
background: transparent;
}
.line.dashed {
box-sizing: border-box;
background: transparent;
}
.line.dashed.horizontal {
border-top: 1px dashed #4af;
border-top-color: #4af;
border-top-color: var(--moveable-color);
}
.line.dashed.vertical {
border-left: 1px dashed #4af;
border-left-color: #4af;
border-left-color: var(--moveable-color);
}
.line.vertical {
transform: translateX(-50%);
}
.line.horizontal {
transform: translateY(-50%);
}
.line.vertical.bold {
width: 2px;
}
.line.horizontal.bold {
height: 2px;
}

.control.origin {
border-color: #f55;
background: #fff;
width: 12px;
height: 12px;
margin-top: -6px;
margin-left: -6px;
pointer-events: none;
}
`).concat([0, 15, 30, 45, 60, 75, 90, 105, 120, 135, 150, 165].map(function(t) {
  return `
.direction[data-rotation="`.concat(t, '"], :global .view-control-rotation').concat(t, ` {
`).concat(Qc(t), `
}
`);
}).join(`
`), `

.line.direction:before {
content: "";
position: absolute;
width: 100%;
height: calc(var(--moveable-line-padding, 0) * 1px);
bottom: 0;
left: 0;
}
.group {
z-index: -1;
}
.area {
position: absolute;
}
.area-pieces {
position: absolute;
top: 0;
left: 0;
display: none;
}
.area.avoid, .area.pass {
pointer-events: none;
}
.area.avoid+.area-pieces {
display: block;
}
.area-piece {
position: absolute;
}

`).concat(gl ? `:global svg *:before {
content:"";
transform-origin: inherit;
}` : "", `
`), uf = [
  [0, 1, 2],
  [1, 0, 3],
  [2, 0, 3],
  [3, 1, 2]
], si = 1e-4, oe = 1e-7, An = 1e-9, li = Math.pow(10, 10), Bo = -li, df = {
  n: [0, -1],
  e: [1, 0],
  s: [0, 1],
  w: [-1, 0],
  nw: [-1, -1],
  ne: [1, -1],
  sw: [-1, 1],
  se: [1, 1]
}, zi = {
  n: [0, 1],
  e: [1, 3],
  s: [3, 2],
  w: [2, 0],
  nw: [0],
  ne: [1],
  sw: [2],
  se: [3]
}, yl = {
  n: 0,
  s: 180,
  w: 270,
  e: 90,
  nw: 315,
  ne: 45,
  sw: 225,
  se: 135
}, bl = [
  "isMoveableElement",
  "updateRect",
  "updateTarget",
  "destroy",
  "dragStart",
  "isInside",
  "hitTest",
  "setState",
  "getRect",
  "request",
  "isDragging",
  "getManager",
  "forceUpdate",
  "waitToChangeTarget",
  "updateSelectors",
  "getTargets",
  "stopDrag",
  "getControlBoxElement",
  "getMoveables",
  "getDragElement"
];
function xn(t, e, r, n, a, i) {
  var o, s;
  i === void 0 && (i = "draggable");
  var l = (s = (o = e.gestos[i]) === null || o === void 0 ? void 0 : o.move(r, t.inputEvent)) !== null && s !== void 0 ? s : {}, u = l.originalDatas || l.datas, d = u[i] || (u[i] = {});
  return I(I({}, l), { isPinch: !!n, parentEvent: !0, datas: d, originalDatas: t.originalDatas });
}
var $r = /* @__PURE__ */ (function() {
  function t(e) {
    var r;
    e === void 0 && (e = "draggable"), this.ableName = e, this.prevX = 0, this.prevY = 0, this.startX = 0, this.startY = 0, this.isDrag = !1, this.isFlag = !1, this.datas = {
      draggable: {}
    }, this.datas = (r = {}, r[e] = {}, r);
  }
  return t.prototype.dragStart = function(e, r) {
    this.isDrag = !1, this.isFlag = !1;
    var n = r.originalDatas;
    return this.datas = n, n[this.ableName] || (n[this.ableName] = {}), I(I({}, this.move(e, r.inputEvent)), { type: "dragstart" });
  }, t.prototype.drag = function(e, r) {
    return this.move([
      e[0] - this.prevX,
      e[1] - this.prevY
    ], r);
  }, t.prototype.move = function(e, r) {
    var n, a, i = !1;
    if (!this.isFlag)
      this.prevX = e[0], this.prevY = e[1], this.startX = e[0], this.startY = e[1], n = e[0], a = e[1], this.isFlag = !0;
    else {
      var o = this.isDrag;
      n = this.prevX + e[0], a = this.prevY + e[1], (e[0] || e[1]) && (this.isDrag = !0), !o && this.isDrag && (i = !0);
    }
    return this.prevX = n, this.prevY = a, {
      type: "drag",
      clientX: n,
      clientY: a,
      inputEvent: r,
      isFirstDrag: i,
      isDrag: this.isDrag,
      distX: n - this.startX,
      distY: a - this.startY,
      deltaX: e[0],
      deltaY: e[1],
      datas: this.datas[this.ableName],
      originalDatas: this.datas,
      parentEvent: !0,
      parentGesto: this
    };
  }, t;
})();
function Mr(t, e, r, n) {
  var a = t.length === 16, i = a ? 4 : 3, o = gr(t, r, n, i), s = O(o, 4), l = O(s[0], 2), u = l[0], d = l[1], f = O(s[1], 2), c = f[0], v = f[1], g = O(s[2], 2), h = g[0], m = g[1], b = O(s[3], 2), x = b[0], C = b[1], w = O(Nt(t, e, i), 2), M = w[0], S = w[1], E = Math.min(u, c, h, x), T = Math.min(d, v, m, C), R = Math.max(u, c, h, x), $ = Math.max(d, v, m, C);
  u = u - E || 0, c = c - E || 0, h = h - E || 0, x = x - E || 0, d = d - T || 0, v = v - T || 0, m = m - T || 0, C = C - T || 0, M = M - E || 0, S = S - T || 0;
  var _ = t[0], B = t[i + 1], A = ae(_ * B);
  return {
    left: E,
    top: T,
    right: R,
    bottom: $,
    origin: [M, S],
    pos1: [u, d],
    pos2: [c, v],
    pos3: [h, m],
    pos4: [x, C],
    direction: A
  };
}
function xl(t, e) {
  var r = e.clientX, n = e.clientY, a = e.datas, i = t.state, o = i.moveableClientRect, s = i.rootMatrix, l = i.is3d, u = i.pos1, d = o.left, f = o.top, c = l ? 4 : 3, v = O(gt(Ar(s, [r - d, n - f], c), u), 2), g = v[0], h = v[1], m = O(Ae({ datas: a, distX: g, distY: h }), 2), b = m[0], x = m[1];
  return [b, x];
}
function pr(t, e) {
  var r = e.datas, n = t.state, a = n.allMatrix, i = n.beforeMatrix, o = n.is3d, s = n.left, l = n.top, u = n.origin, d = n.offsetMatrix, f = n.targetMatrix, c = n.transformOrigin, v = o ? 4 : 3;
  r.is3d = o, r.matrix = a, r.targetMatrix = f, r.beforeMatrix = i, r.offsetMatrix = d, r.transformOrigin = c, r.inverseMatrix = Oe(a, v), r.inverseBeforeMatrix = Oe(i, v), r.absoluteOrigin = dr($t([s, l], u), v), r.startDragBeforeDist = ee(r.inverseBeforeMatrix, r.absoluteOrigin, v), r.startDragDist = ee(r.inverseMatrix, r.absoluteOrigin, v);
}
function cf(t) {
  return Mr(t.datas.beforeTransform, [50, 50], 100, 100).direction;
}
function fa(t, e, r) {
  var n = e.datas, a = e.originalDatas.beforeRenderable, i = n.transformIndex, o = a.nextTransforms, s = o.length, l = a.nextTransformAppendedIndexes, u = -1;
  i === -1 ? (r === "translate" ? u = 0 : r === "rotate" && (u = Fe(o, function(v) {
    return v.match(/scale\(/g);
  })), u === -1 && (u = o.length), n.transformIndex = u) : de(l, function(v) {
    return v.index === i && v.functionName === r;
  }) ? u = i : u = i + l.filter(function(v) {
    return v.index < i;
  }).length;
  var d = zv(o, t.state, u), f = d.targetFunction, c = r === "rotate" ? "rotateZ" : r;
  n.beforeFunctionTexts = d.beforeFunctionTexts, n.afterFunctionTexts = d.afterFunctionTexts, n.beforeTransform = d.beforeFunctionMatrix, n.beforeTransform2 = d.beforeFunctionMatrix2, n.targetTansform = d.targetFunctionMatrix, n.afterTransform = d.afterFunctionMatrix, n.afterTransform2 = d.afterFunctionMatrix2, n.targetAllTransform = d.allFunctionMatrix, f.functionName === c ? (n.afterFunctionTexts.splice(0, 1), n.isAppendTransform = !1) : s > u && (n.isAppendTransform = !0, a.nextTransformAppendedIndexes = K(K([], O(l), !1), [{
    functionName: r,
    index: u,
    isAppend: !0
  }], !1));
}
function va(t, e, r) {
  return "".concat(t.beforeFunctionTexts.join(" "), " ").concat(t.isAppendTransform ? r : e, " ").concat(t.afterFunctionTexts.join(" "));
}
function ff(t) {
  var e = t.datas, r = t.distX, n = t.distY, a = O(wl({ datas: e, distX: r, distY: n }), 2), i = a[0], o = a[1], s = Cl(e, gc([i, o], 4));
  return ee(s, dr([0, 0, 0], 4), 4);
}
function Cl(t, e, r) {
  var n = t.beforeTransform, a = t.afterTransform, i = t.beforeTransform2, o = t.afterTransform2, s = t.targetAllTransform, l = r ? At(s, e, 4) : At(e, s, 4), u = At(Oe(r ? i : n, 4), l, 4), d = At(u, Oe(r ? o : a, 4), 4);
  return d;
}
function wl(t) {
  var e = t.datas, r = t.distX, n = t.distY, a = e.inverseBeforeMatrix, i = e.is3d, o = e.startDragBeforeDist, s = e.absoluteOrigin, l = i ? 4 : 3;
  return gt(ee(a, $t(s, [r, n]), l), o);
}
function Ae(t, e) {
  var r = t.datas, n = t.distX, a = t.distY, i = r.inverseBeforeMatrix, o = r.inverseMatrix, s = r.is3d, l = r.startDragBeforeDist, u = r.startDragDist, d = r.absoluteOrigin, f = s ? 4 : 3;
  return gt(ee(e ? i : o, $t(d, [n, a]), f), e ? l : u);
}
function vf(t, e) {
  var r = t.datas, n = t.distX, a = t.distY;
  r.beforeMatrix;
  var i = r.matrix, o = r.is3d;
  r.startDragBeforeDist;
  var s = r.startDragDist, l = r.absoluteOrigin, u = o ? 4 : 3;
  return gt(ee(i, $t(s, [n, a]), u), l);
}
function pf(t, e, r, n, a, i) {
  return n === void 0 && (n = e), a === void 0 && (a = r), i === void 0 && (i = [0, 0]), t ? t.map(function(o, s) {
    var l = fn(o), u = l.value, d = l.unit, f = s ? a : n, c = s ? r : e;
    if (o === "%" || isNaN(u)) {
      var v = f ? i[s] / f : 0;
      return c * v;
    } else if (d !== "%")
      return u;
    return c * u / 100;
  }) : i;
}
function Sl(t) {
  var e = [];
  return t[1] >= 0 && (t[0] >= 0 && e.push(3), t[0] <= 0 && e.push(2)), t[1] <= 0 && (t[0] >= 0 && e.push(1), t[0] <= 0 && e.push(0)), e;
}
function gf(t, e) {
  return Sl(e).map(function(r) {
    return t[r];
  });
}
function Na(t, e) {
  var r = (e + 1) / 2;
  return [
    Un(t[0][0], t[1][0], r, 1 - r),
    Un(t[0][1], t[1][1], r, 1 - r)
  ];
}
function Kt(t, e) {
  var r = Na([t[0], t[1]], e[0]), n = Na([t[2], t[3]], e[0]);
  return Na([r, n], e[1]);
}
function hf(t, e, r, n, a, i) {
  var o = gr(e, r, n, a), s = Kt(o, i), l = t[0] - s[0], u = t[1] - s[1];
  return [l, u];
}
function Cn(t, e, r, n) {
  return At(t, rn(e, n, r), n);
}
function mf(t, e, r, n) {
  var a = t.transformOrigin, i = t.offsetMatrix, o = t.is3d, s = o ? 4 : 3, l;
  if (ue(r)) {
    var u = e.beforeTransform, d = e.afterTransform;
    n ? l = Me(ln(r), 4, s) : l = Me(At(At(u, ln([r]), 4), d, 4), 4, s);
  } else
    l = r;
  return Cn(i, l, a, s);
}
function yf(t, e) {
  var r = t.transformOrigin, n = t.offsetMatrix, a = t.is3d, i = t.targetMatrix, o = t.targetAllTransform, s = a ? 4 : 3;
  return Cn(n, At(o || i, Ii(e, s), s), r, s);
}
function pa(t, e) {
  var r = Nr(e);
  return {
    setTransform: function(n, a) {
      a === void 0 && (a = -1), r.startTransforms = Xt(n) ? n : Ke(n), ui(t, e, a);
    },
    setTransformIndex: function(n) {
      ui(t, e, n);
    }
  };
}
function ga(t, e, r) {
  var n = Nr(e), a = n.startTransforms;
  ui(t, e, Fe(a, function(i) {
    return i.indexOf("".concat(r, "(")) === 0;
  }));
}
function ui(t, e, r) {
  var n = Nr(e), a = e.datas;
  if (a.transformIndex = r, r !== -1) {
    var i = n.startTransforms[r];
    if (i) {
      var o = t.state, s = Rr([i], {
        "x%": function(l) {
          return l / 100 * o.offsetWidth;
        },
        "y%": function(l) {
          return l / 100 * o.offsetHeight;
        }
      });
      a.startValue = s[0].functionValue;
    }
  }
}
function Gi(t, e) {
  var r = Nr(t);
  r.nextTransforms = Ke(e);
}
function Nr(t) {
  return t.originalDatas.beforeRenderable;
}
function Qn(t) {
  var e = t.originalDatas.beforeRenderable;
  return e.nextTransforms;
}
function _n(t) {
  return (Qn(t) || []).join(" ");
}
function Bn(t) {
  return Nr(t).nextStyle;
}
function Dl(t, e, r, n, a) {
  Gi(a, e);
  var i = ne.drag(t, xn(a, t.state, r, n)), o = i ? i.transform : e;
  return I(I({ transform: e, drag: i }, ie({
    transform: o
  }, a)), { afterTransform: o });
}
function Ni(t, e, r, n, a, i) {
  var o = mf(t.state, a, e, i), s = Cf(t, r, n, o);
  return s;
}
function El(t, e, r, n, a, i, o) {
  var s = Ni(t, e, r, a, i, o), l = t.state, u = l.left, d = l.top, f = t.props.groupable, c = f ? u : 0, v = f ? d : 0, g = gt(n, s);
  return gt(g, [c, v]);
}
function bf(t, e, r, n, a, i, o) {
  var s = El(t, e, r, n, a, i, o);
  return s;
}
function xf(t, e, r) {
  return [
    e ? -1 + t[0] / (e / 2) : 0,
    r ? -1 + t[1] / (r / 2) : 0
  ];
}
function Cf(t, e, r, n) {
  n === void 0 && (n = t.state.allMatrix);
  var a = t.state, i = a.width, o = a.height, s = a.is3d, l = s ? 4 : 3, u = [
    i / 2 * (1 + e[0]) + r[0],
    o / 2 * (1 + e[1]) + r[1]
  ];
  return Nt(n, u, l);
}
function wf(t, e, r) {
  var n = r.fixedDirection, a = r.fixedPosition, i = r.fixedOffset;
  return El(t, "rotate(".concat(e, "deg)"), n, a, i, r);
}
function Sf(t, e, r, n, a, i) {
  var o = t.props.groupable, s = t.state, l = s.transformOrigin, u = s.offsetMatrix, d = s.is3d, f = s.width, c = s.height, v = s.left, g = s.top, h = i.fixedDirection, m = i.nextTargetMatrix || s.targetMatrix, b = d ? 4 : 3, x = pf(a, e, r, f, c, l), C = o ? v : 0, w = o ? g : 0, M = Cn(u, m, x, b), S = hf(n, M, e, r, b, h);
  return gt(S, [C, w]);
}
function Df(t, e) {
  return Kt(be(t.state), e);
}
function Ef(t, e) {
  var r = t.targetGesto, n = t.controlGesto, a;
  return r?.isFlag() && (a = r.getEventData()[e]), !a && n?.isFlag() && (a = n.getEventData()[e]), a || {};
}
function Pf(t) {
  if (t && t.getRootNode) {
    var e = t.getRootNode();
    if (e.nodeType === 11)
      return e;
  }
}
function Mf(t) {
  var e = t("scale"), r = t("rotate"), n = t("translate"), a = [];
  return n && n !== "0px" && n !== "none" && a.push("translate(".concat(n.split(/\s+/).join(","), ")")), r && r !== "1" && r !== "none" && a.push("rotate(".concat(r, ")")), e && e !== "1" && e !== "none" && a.push("scale(".concat(e.split(/\s+/).join(","), ")")), a;
}
function Pl(t, e, r) {
  for (var n = t, a = [], i = Ei(t) || tr(t), o = !r && t === e || t === i, s = o, l = !1, u = 3, d, f, c, v = !1, g = dn(e, e, !0).offsetParent, h = 1; n && !s; ) {
    s = o;
    var m = ce(n), b = m("position"), x = Kl(n), C = b === "fixed", w = Mf(m), M = hc(Dv(x)), S = void 0, E = !1, T = !1, R = 0, $ = 0, _ = 0, B = 0, A = {
      hasTransform: !1,
      fixedContainer: null
    };
    C && (v = !0, A = kv(n), g = A.fixedContainer);
    var G = M.length;
    !l && (G === 16 || w.length) && (l = !0, u = 4, gi(a), c && (c = Me(c, 3, 4))), l && G === 9 && (M = Me(M, 3, 4));
    var N = Tv(n, t), W = N.tagName, X = N.hasOffset, V = N.isSVG, j = N.origin, U = N.targetOrigin, F = N.offset, rt = O(F, 2), et = rt[0], J = rt[1];
    W === "svg" && !n.ownerSVGElement && c && (a.push({
      type: "target",
      target: n,
      matrix: Rv(n, u)
    }), a.push({
      type: "offset",
      target: n,
      matrix: _t(u)
    }));
    var nt = parseFloat(m("zoom")) || 1;
    if (C)
      S = A.fixedContainer, E = !0;
    else {
      var tt = dn(n, e, !1, !0, m), Z = tt.offsetZoom;
      if (S = tt.offsetParent, E = tt.isEnd, T = tt.isStatic, h *= Z, (tt.isCustomElement || Z !== 1) && T)
        et -= S.offsetLeft, J -= S.offsetTop;
      else if (af || nf) {
        var vt = tt.parentSlotElement;
        if (vt) {
          for (var xt = S, Mt = 0, Q = 0; xt && Pf(xt); )
            Mt += xt.offsetLeft, Q += xt.offsetTop, xt = xt.offsetParent;
          et -= Mt, J -= Q;
        }
      }
    }
    if (pl && !of && X && !V && T && (b === "relative" || b === "static") && (et -= S.offsetLeft, J -= S.offsetTop, o = o || E), C)
      X && A.hasTransform && (_ = S.clientLeft, B = S.clientTop);
    else if (X && g !== S && (R = S.clientLeft, $ = S.clientTop), X && S === i) {
      var ut = Zl(n, !1);
      et += ut[0], J += ut[1];
    }
    if (a.push({
      type: "target",
      target: n,
      matrix: rn(M, u, j)
    }), w.length && (a.push({
      type: "offset",
      target: n,
      matrix: _t(u)
    }), a.push({
      type: "target",
      target: n,
      matrix: rn(ln(w), u, j)
    })), X) {
      var Tt = n === t, yt = Tt ? 0 : n.scrollLeft, ct = Tt ? 0 : n.scrollTop;
      a.push({
        type: "offset",
        target: n,
        matrix: cr([
          et - yt + R - _,
          J - ct + $ - B
        ], u)
      });
    } else
      a.push({
        type: "offset",
        target: n,
        origin: j
      });
    if (nt !== 1 && a.push({
      type: "zoom",
      target: n,
      matrix: rn(Ii([nt, nt], u), u, [0, 0])
    }), c || (c = M), d || (d = j), f || (f = U), s || C)
      break;
    n = S, o = E, (!r || n === i) && (s = o);
  }
  return c || (c = _t(u)), d || (d = [0, 0]), f || (f = [0, 0]), {
    zoom: h,
    offsetContainer: g,
    matrixes: a,
    targetMatrix: c,
    transformOrigin: d,
    targetOrigin: f,
    is3d: l,
    hasFixed: v
  };
}
var ir = null, or = null, wr = null;
function Ir(t) {
  t ? (window.Map && (ir = /* @__PURE__ */ new Map(), or = /* @__PURE__ */ new Map()), wr = []) : (ir = null, wr = null, or = null);
}
function Tf(t) {
  var e = or?.get(t);
  if (e)
    return e;
  var r = nn(t, !0);
  return or && or.set(t, r), r;
}
function kf(t, e) {
  if (wr) {
    var r = de(wr, function(a) {
      return a[0][0] == t && a[0][1] == e;
    });
    if (r)
      return r[1];
  }
  var n = Pl(t, e, !0);
  return wr && wr.push([[t, e], n]), n;
}
function ce(t) {
  var e = ir?.get(t);
  if (!e) {
    var r = Ue(t).getComputedStyle(t);
    if (!ir)
      return function(i) {
        return r[i];
      };
    e = {
      style: r,
      cached: {}
    }, ir.set(t, e);
  }
  var n = e.cached, a = e.style;
  return function(i) {
    return i in n || (n[i] = a[i]), n[i];
  };
}
function Ee(t, e, r) {
  var n = r.originalDatas;
  n.groupable = n.groupable || {};
  var a = n.groupable;
  a.childDatas = a.childDatas || [];
  var i = a.childDatas;
  return t.moveables.map(function(o, s) {
    return i[s] = i[s] || {}, i[s][e] = i[s][e] || {}, I(I({}, r), { isRequestChild: !0, datas: i[s][e], originalDatas: i[s] });
  });
}
function La(t, e, r, n, a, i, o) {
  var s = !!r.match(/Start$/g), l = !!r.match(/End$/g), u = a.isPinch, d = a.datas, f = Ee(t, e.name, a), c = t.moveables, v = [], g = f.map(function(h, m) {
    var b = c[m], x = b.state, C = x.gestos, w = h;
    if (s)
      w = new $r(o).dragStart(n, h), v.push(w);
    else {
      if (C[o] || (C[o] = d.childGestos[m]), !C[o])
        return;
      w = xn(h, x, n, u, i, o), v.push(w);
    }
    var M = e[r](b, I(I({}, w), { parentFlag: !0 }));
    return l && (C[o] = null), M;
  });
  return s && (d.childGestos = c.map(function(h) {
    return h.state.gestos[o];
  })), {
    eventParams: g,
    childEvents: v
  };
}
function Le(t, e, r, n, a, i) {
  a === void 0 && (a = function(d, f) {
    return f;
  });
  var o = !!r.match(/End$/g), s = Ee(t, e.name, n), l = t.moveables, u = s.map(function(d, f) {
    var c = l[f], v = d;
    v = a(c, d);
    var g = e[r](c, I(I({}, v), { parentFlag: !0 }));
    return o && (c.state.gestos = {}), g;
  });
  return u;
}
function ta(t, e, r, n) {
  var a = r.fixedDirection, i = r.fixedPosition, o = n.datas.startPositions || be(e.state), s = Kt(o, a), l = O(ee(mn(-t.rotation / 180 * Math.PI, 3), [s[0] - i[0], s[1] - i[1], 1], 3), 2), u = l[0], d = l[1];
  return n.datas.originalX = u, n.datas.originalY = d, n;
}
function Ml(t, e, r, n) {
  var a = t.getState(), i = a.renderPoses, o = a.rotation, s = a.direction, l = vr(t.props, e).zoom, u = en(o / Math.PI * 180), d = {}, f = t.renderState;
  f.renderDirectionMap || (f.renderDirectionMap = {});
  var c = f.renderDirectionMap;
  r.forEach(function(g) {
    var h = g.dir;
    d[h] = !0;
  });
  var v = ae(s);
  return r.map(function(g) {
    var h = g.data, m = g.classNames, b = g.dir, x = zi[b];
    if (!x || !d[b])
      return null;
    c[b] = !0;
    var C = (Ct(u, 15) + v * yl[b] + 720) % 180, w = {};
    return He(h).forEach(function(M) {
      w["data-".concat(M)] = h[M];
    }), n.createElement("div", I({ className: pt.apply(void 0, K(["control", "direction", b, e], O(m), !1)), "data-rotation": C, "data-direction": b }, w, { key: "direction-".concat(b), style: aa.apply(void 0, K([o, l], O(x.map(function(M) {
      return i[M];
    })), !1)) }));
  });
}
function Tl(t, e, r, n) {
  var a = vr(t.props, r), i = a.renderDirections, o = i === void 0 ? e : i, s = a.displayAroundControls;
  if (!o)
    return [];
  var l = o === !0 ? _i : o;
  return K(K([], O(s ? Il(t, n, r, l) : []), !1), O(Ml(t, r, l.map(function(u) {
    return {
      data: {},
      classNames: [],
      dir: u
    };
  }), n)), !1);
}
function un(t, e, r, n, a, i) {
  for (var o = [], s = 6; s < arguments.length; s++)
    o[s - 6] = arguments[s];
  var l = Vt(r, n), u = e ? Ct(l / Math.PI * 180, 15) % 180 : -1;
  return t.createElement("div", { key: "line-".concat(i), className: pt.apply(void 0, K(["line", "direction", e ? "edge" : "", e], O(o), !1)), "data-rotation": u, "data-line-key": i, "data-direction": e, style: Zr(r, n, a, l) });
}
function kl(t, e, r, n, a) {
  var i = r === !0 ? Zc : r;
  return i.map(function(o, s) {
    var l = O(zi[o], 2), u = l[0], d = l[1];
    if (d != null)
      return un(t, o, n[u], n[d], a, "".concat(e, "Edge").concat(s), e);
  }).filter(Boolean);
}
function Rl(t) {
  return function(e, r) {
    var n = vr(e.props, t).edge;
    return n && (n === !0 || n.length) ? K(K([], O(kl(r, t, n, e.getState().renderPoses, e.props.zoom)), !1), O(Rf(e, t, r)), !1) : $l(e, t, r);
  };
}
function $l(t, e, r) {
  return Tl(t, _i, e, r);
}
function Rf(t, e, r) {
  return Tl(t, ["nw", "ne", "sw", "se"], e, r);
}
function Il(t, e, r, n) {
  var a = t.renderState;
  a.renderDirectionMap || (a.renderDirectionMap = {});
  var i = t.getState(), o = i.renderPoses, s = i.rotation, l = i.direction, u = a.renderDirectionMap, d = t.props.zoom, f = ae(l), c = s / Math.PI * 180;
  return (n || He(u)).map(function(v) {
    var g = zi[v];
    if (!g)
      return null;
    var h = (Ct(c, 15) + f * yl[v] + 720) % 180, m = ["around-control"];
    return r && m.push("direction", r), e.createElement("div", { className: pt.apply(void 0, K([], O(m), !1)), "data-rotation": h, "data-direction": v, key: "direction-around-".concat(v), style: aa.apply(void 0, K([s, d], O(g.map(function(b) {
      return o[b];
    })), !1)) });
  });
}
function Li(t, e, r) {
  var n = t || {}, a = n.position, i = a === void 0 ? "client" : a, o = n.left, s = o === void 0 ? -1 / 0 : o, l = n.top, u = l === void 0 ? -1 / 0 : l, d = n.right, f = d === void 0 ? 1 / 0 : d, c = n.bottom, v = c === void 0 ? 1 / 0 : c, g = {
    position: i,
    left: s,
    top: u,
    right: f,
    bottom: v
  };
  return {
    vertical: zo(g, e, !0),
    horizontal: zo(g, r, !1)
  };
}
function ha(t, e) {
  var r = t.state, n = r.containerClientRect, a = n.clientHeight, i = n.clientWidth, o = n.clientLeft, s = n.clientTop, l = r.snapOffset, u = l.left, d = l.top, f = l.right, c = l.bottom, v = e || t.props.bounds || {}, g = v.position || "client", h = g === "css", m = v.left, b = m === void 0 ? -1 / 0 : m, x = v.top, C = x === void 0 ? -1 / 0 : x, w = v.right, M = w === void 0 ? h ? -1 / 0 : 1 / 0 : w, S = v.bottom, E = S === void 0 ? h ? -1 / 0 : 1 / 0 : S;
  return h && (M = i + f - u - M, E = a + c - d - E), {
    left: b + u - o,
    right: M + u - o,
    top: C + d - s,
    bottom: E + d - s
  };
}
function $f(t, e, r) {
  var n = ha(t), a = n.left, i = n.top, o = n.right, s = n.bottom, l = O(r, 2), u = l[0], d = l[1], f = O(gt(r, e), 2), c = f[0], v = f[1];
  Y(c) < oe && (c = 0), Y(v) < oe && (v = 0);
  var g = v > 0, h = c > 0, m = {
    isBound: !1,
    offset: 0,
    pos: 0
  }, b = {
    isBound: !1,
    offset: 0,
    pos: 0
  };
  if (c === 0 && v === 0)
    return {
      vertical: m,
      horizontal: b
    };
  if (c === 0)
    g ? s < d && (b.pos = s, b.offset = d - s) : i > d && (b.pos = i, b.offset = d - i);
  else if (v === 0)
    h ? o < u && (m.pos = o, m.offset = u - o) : a > u && (m.pos = a, m.offset = u - a);
  else {
    var x = v / c, C = r[1] - x * u, w = 0, M = 0, S = !1;
    h && o <= u ? (w = x * o + C, M = o, S = !0) : !h && u <= a && (w = x * a + C, M = a, S = !0), S && (w < i || w > s) && (S = !1), S || (g && s <= d ? (w = s, M = (w - C) / x, S = !0) : !g && d <= i && (w = i, M = (w - C) / x, S = !0)), S && (m.isBound = !0, m.pos = M, m.offset = u - M, b.isBound = !0, b.pos = w, b.offset = d - w);
  }
  return {
    vertical: m,
    horizontal: b
  };
}
function zo(t, e, r) {
  var n = t[r ? "left" : "top"], a = t[r ? "right" : "bottom"], i = Math.min.apply(Math, K([], O(e), !1)), o = Math.max.apply(Math, K([], O(e), !1)), s = [];
  return n + 1 > i && s.push({
    direction: "start",
    isBound: !0,
    offset: i - n,
    pos: n
  }), a - 1 < o && s.push({
    direction: "end",
    isBound: !0,
    offset: o - a,
    pos: a
  }), s.length || s.push({
    isBound: !1,
    offset: 0,
    pos: 0
  }), s.sort(function(l, u) {
    return Y(u.offset) - Y(l.offset);
  });
}
function Go(t, e, r) {
  var n = r ? t.map(function(a) {
    return hn(a, r);
  }) : t;
  return n.some(function(a) {
    return a[0] < e.left && Y(a[0] - e.left) > 0.1 || a[0] > e.right && Y(a[0] - e.right) > 0.1 || a[1] < e.top && Y(a[1] - e.top) > 0.1 || a[1] > e.bottom && Y(a[1] - e.bottom) > 0.1;
  });
}
function If(t, e, r) {
  var n = ye(t), a = Math.sqrt(n * n - e * e) || 0;
  return [a, -a].sort(function(i, o) {
    return Y(i - t[r ? 0 : 1]) - Y(o - t[r ? 0 : 1]);
  }).map(function(i) {
    return Vt([0, 0], r ? [i, e] : [e, i]);
  });
}
function Of(t, e, r, n, a) {
  if (!t.props.bounds)
    return [];
  var i = a * Math.PI / 180, o = ha(t), s = o.left, l = o.top, u = o.right, d = o.bottom, f = s - n[0], c = u - n[0], v = l - n[1], g = d - n[1], h = {
    left: f,
    top: v,
    right: c,
    bottom: g
  };
  if (!Go(r, h, 0))
    return [];
  var m = [];
  return [
    [f, 0],
    [c, 0],
    [v, 1],
    [g, 1]
  ].forEach(function(b) {
    var x = O(b, 2), C = x[0], w = x[1];
    r.forEach(function(M) {
      var S = Vt([0, 0], M);
      m.push.apply(m, K([], O(If(M, C, w).map(function(E) {
        return i + E - S;
      }).filter(function(E) {
        return !Go(e, h, E);
      }).map(function(E) {
        return Ct(E * 180 / Math.PI, oe);
      })), !1));
    });
  }), m;
}
var Af = ["left", "right", "center"], _f = ["top", "bottom", "middle"], No = {
  left: "start",
  right: "end",
  center: "center",
  top: "start",
  bottom: "end",
  middle: "center"
}, Ze = {
  start: "left",
  end: "right",
  center: "center"
}, Je = {
  start: "top",
  end: "bottom",
  center: "middle"
};
function Sr() {
  return {
    left: !1,
    top: !1,
    right: !1,
    bottom: !1
  };
}
function Lr(t, e) {
  var r = t.props, n = r.snappable, a = r.bounds, i = r.innerBounds, o = r.verticalGuidelines, s = r.horizontalGuidelines, l = r.snapGridWidth, u = r.snapGridHeight, d = t.state, f = d.guidelines, c = d.enableSnap;
  return !n || !c || e && n !== !0 && n.indexOf(e) < 0 ? !1 : !!(l || u || a || i || f && f.length || o && o.length || s && s.length);
}
function Fi(t) {
  return t === !1 ? {} : t === !0 || !t ? { left: !0, right: !0, top: !0, bottom: !0 } : t;
}
function Bf(t, e) {
  var r = Fi(t), n = {};
  for (var a in r)
    a in e && r[a] && (n[a] = e[a]);
  return n;
}
function Hi(t, e) {
  var r = Bf(t, e), n = _f.filter(function(i) {
    return i in r;
  }), a = Af.filter(function(i) {
    return i in r;
  });
  return {
    horizontalNames: n,
    verticalNames: a,
    horizontal: n.map(function(i) {
      return r[i];
    }),
    vertical: a.map(function(i) {
      return r[i];
    })
  };
}
function zf(t, e, r) {
  var n = Nt(t, [e.clientLeft, e.clientTop], r);
  return [
    e.left + n[0],
    e.top + n[1]
  ];
}
function Gf(t) {
  var e = O(t, 2), r = e[0], n = e[1], a = n[0] - r[0], i = n[1] - r[1];
  Math.abs(a) < Yt && (a = 0), Math.abs(i) < Yt && (i = 0);
  var o = 0, s = 0, l = 0;
  return a ? i ? (o = -i / a, s = 1, l = o * r[0] - r[1]) : (s = 1, l = -r[1]) : (o = -1, l = r[0]), [o, s, l].map(function(u) {
    return Ct(u, Yt);
  });
}
var Ol = "snapRotationThreshold", Al = "snapRotationDegrees", _l = "snapHorizontalThreshold", Bl = "snapVerticalThreshold";
function ma(t, e, r, n, a, i, o) {
  var s;
  n === void 0 && (n = []), a === void 0 && (a = []);
  var l = t.props, u = ((s = t.state.snapThresholdInfo) === null || s === void 0 ? void 0 : s.multiples) || [1, 1], d = ts(o, l[_l], 5), f = ts(i, l[Bl], 5);
  return zl(t.state.guidelines, e, r, n, a, d, f, u);
}
function zl(t, e, r, n, a, i, o, s) {
  return {
    vertical: Fo(t, "vertical", e, o * s[0], n),
    horizontal: Fo(t, "horizontal", r, i * s[1], a)
  };
}
function Nf(t, e, r) {
  var n = O(r, 2), a = n[0], i = n[1], o = O(e, 2), s = o[0], l = o[1], u = O(gt(r, e), 2), d = u[0], f = u[1], c = f > 0, v = d > 0;
  d = ia(d), f = ia(f);
  var g = {
    isSnap: !1,
    offset: 0,
    pos: 0
  }, h = {
    isSnap: !1,
    offset: 0,
    pos: 0
  };
  if (d === 0 && f === 0)
    return {
      vertical: g,
      horizontal: h
    };
  var m = ma(t, d ? [a] : [], f ? [i] : [], [], [], void 0, void 0), b = m.vertical, x = m.horizontal;
  b.posInfos.filter(function(W) {
    var X = W.pos;
    return v ? X >= s : X <= s;
  }), x.posInfos.filter(function(W) {
    var X = W.pos;
    return c ? X >= l : X <= l;
  }), b.isSnap = b.posInfos.length > 0, x.isSnap = x.posInfos.length > 0;
  var C = di(b), w = C.isSnap, M = C.guideline, S = di(x), E = S.isSnap, T = S.guideline, R = E ? T.pos[1] : 0, $ = w ? M.pos[0] : 0;
  if (d === 0)
    E && (h.isSnap = !0, h.pos = T.pos[1], h.offset = i - h.pos);
  else if (f === 0)
    w && (g.isSnap = !0, g.pos = $, g.offset = a - $);
  else {
    var _ = f / d, B = r[1] - _ * a, A = 0, G = 0, N = !1;
    w ? (G = $, A = _ * G + B, N = !0) : E && (A = R, G = (A - B) / _, N = !0), N && (g.isSnap = !0, g.pos = G, g.offset = a - G, h.isSnap = !0, h.pos = A, h.offset = i - A);
  }
  return {
    vertical: g,
    horizontal: h
  };
}
function je(t) {
  var e = "";
  return t === -1 || t === "top" || t === "left" ? e = "start" : t === 0 || t === "center" || t === "middle" ? e = "center" : (t === 1 || t === "right" || t === "bottom") && (e = "end"), e;
}
function Lo(t, e, r, n) {
  var a = Hi(t.props.snapDirections, e), i = ma(t, a.vertical, a.horizontal, a.verticalNames.map(function(l) {
    return je(l);
  }), a.horizontalNames.map(function(l) {
    return je(l);
  }), r, n), o = je(a.horizontalNames[i.horizontal.index]), s = je(a.verticalNames[i.vertical.index]);
  return {
    vertical: I(I({}, i.vertical), { direction: s }),
    horizontal: I(I({}, i.horizontal), { direction: o })
  };
}
function di(t) {
  var e = t.isSnap;
  if (!e)
    return {
      isSnap: !1,
      offset: 0,
      dist: -1,
      pos: 0,
      guideline: null
    };
  var r = t.posInfos[0], n = r.guidelineInfos[0], a = n.offset, i = n.dist, o = n.guideline;
  return {
    isSnap: e,
    offset: a,
    dist: i,
    pos: r.pos,
    guideline: o
  };
}
function Fo(t, e, r, n, a) {
  var i, o;
  if (a === void 0 && (a = []), !t || !t.length)
    return {
      isSnap: !1,
      index: -1,
      direction: "",
      posInfos: []
    };
  var s = e === "vertical", l = s ? 0 : 1, u = r.map(function(f, c) {
    var v = a[c] || "", g = t.map(function(h) {
      var m = h.pos, b = f - m[l];
      return {
        offset: b,
        dist: Y(b),
        guideline: h,
        direction: v
      };
    }).filter(function(h) {
      var m = h.guideline, b = h.dist, x = m.type;
      return !(x !== e || b > n);
    }).sort(function(h, m) {
      return h.dist - m.dist;
    });
    return {
      pos: f,
      index: c,
      guidelineInfos: g,
      direction: v
    };
  }).filter(function(f) {
    return f.guidelineInfos.length > 0;
  }).sort(function(f, c) {
    return f.guidelineInfos[0].dist - c.guidelineInfos[0].dist;
  }), d = u.length > 0;
  return {
    isSnap: d,
    index: d ? u[0].index : -1,
    direction: (o = (i = u[0]) === null || i === void 0 ? void 0 : i.direction) !== null && o !== void 0 ? o : "",
    posInfos: u
  };
}
function Lf(t, e, r, n, a) {
  var i = [];
  r[0] && r[1] ? i = [
    r,
    [-r[0], r[1]],
    [r[0], -r[1]]
  ] : !r[0] && !r[1] ? [
    [-1, -1],
    [1, -1],
    [1, 1],
    [-1, 1]
  ].forEach(function(c, v, g) {
    var h = g[v + 1] || g[0];
    i.push(c), i.push([
      (c[0] + h[0]) / 2,
      (c[1] + h[1]) / 2
    ]);
  }) : t.props.keepRatio ? i.push([-1, -1], [-1, 1], [1, -1], [1, 1], r) : (i.push.apply(i, K([], O(gf([
    [-1, -1],
    [1, -1],
    [-1, -1],
    [1, 1]
  ], r)), !1)), i.length > 1 && i.push([
    (i[0][0] + i[1][0]) / 2,
    (i[0][1] + i[1][1]) / 2
  ]));
  var o = i.map(function(c) {
    return Kt(e, c);
  }), s = o.map(function(c) {
    return c[0];
  }), l = o.map(function(c) {
    return c[1];
  }), u = ma(t, s, l, i.map(function(c) {
    return je(c[0]);
  }), i.map(function(c) {
    return je(c[1]);
  }), n, a), d = je(i.map(function(c) {
    return c[0];
  })[u.vertical.index]), f = je(i.map(function(c) {
    return c[1];
  })[u.horizontal.index]);
  return {
    vertical: I(I({}, u.vertical), { direction: d }),
    horizontal: I(I({}, u.horizontal), { direction: f })
  };
}
function Gl(t, e) {
  var r = Y(t.offset), n = Y(e.offset);
  return t.isBound && e.isBound ? n - r : t.isBound ? -1 : e.isBound ? 1 : t.isSnap && e.isSnap ? n - r : t.isSnap ? -1 : e.isSnap || r < oe ? 1 : n < oe ? -1 : r - n;
}
function ea(t, e) {
  return t.slice().sort(function(r, n) {
    var a = r.sign[e], i = n.sign[e], o = r.offset[e], s = n.offset[e];
    if (a) {
      if (!i)
        return -1;
    } else return 1;
    return Gl({ isBound: r.isBound, isSnap: r.isSnap, offset: o }, { isBound: n.isBound, isSnap: n.isSnap, offset: s });
  })[0];
}
function Ff(t, e, r) {
  var n = [];
  if (r)
    Y(e[0]) !== 1 || Y(e[1]) !== 1 ? n.push([e, [-1, -1]], [e, [-1, 1]], [e, [1, -1]], [e, [1, 1]]) : n.push([e, [t[0], -t[1]]], [e, [-t[0], t[1]]]), n.push([e, t]);
  else if (t[0] && t[1] || !t[0] && !t[1]) {
    var a = t[0] ? t : [1, 1];
    [1, -1].forEach(function(o) {
      [1, -1].forEach(function(s) {
        var l = [o * a[0], s * a[1]];
        e[0] === l[0] && e[1] === l[1] || n.push([e, l]);
      });
    });
  } else if (t[0]) {
    var i = Y(e[0]) === 1 ? [1] : [1, -1];
    i.forEach(function(o) {
      n.push([
        [e[0], -1],
        [o * t[0], -1]
      ], [
        [e[0], 0],
        [o * t[0], 0]
      ], [
        [e[0], 1],
        [o * t[0], 1]
      ]);
    });
  } else if (t[1]) {
    var i = Y(e[1]) === 1 ? [1] : [1, -1];
    i.forEach(function(s) {
      n.push([
        [-1, e[1]],
        [-1, s * t[1]]
      ], [
        [0, e[1]],
        [0, s * t[1]]
      ], [
        [1, e[1]],
        [1, s * t[1]]
      ]);
    });
  }
  return n;
}
function Nl(t, e) {
  var r = Ua([e[0][0], e[1][0]]), n = Ua([e[0][1], e[1][1]]);
  return {
    vertical: r <= t[0],
    horizontal: n <= t[1]
  };
}
function Vi(t, e) {
  var r = O(e, 2), n = r[0], a = r[1], i = a[0] - n[0], o = a[1] - n[1];
  Y(i) < oe && (i = 0), Y(o) < oe && (o = 0);
  var s, l;
  if (!i)
    s = n[0], l = t[0];
  else if (!o)
    s = n[1], l = t[1];
  else {
    var u = o / i;
    s = u * (t[0] - n[0]) + n[1], l = t[1];
  }
  return s - l;
}
function Ll(t, e, r, n) {
  return n === void 0 && (n = oe), t.every(function(a) {
    var i = Vi(a, e), o = i <= 0;
    return o === r || Y(i) <= n;
  });
}
function Ho(t, e, r, n, a) {
  return a === void 0 && (a = 0), n && e - a <= t || !n && t <= r + a ? {
    isBound: !0,
    offset: n ? e - t : r - t
  } : {
    isBound: !1,
    offset: 0
  };
}
function Hf(t, e) {
  var r = e.line, n = e.centerSign, a = e.verticalSign, i = e.horizontalSign, o = e.lineConstants, s = t.props.innerBounds;
  if (!s)
    return {
      isAllBound: !1,
      isBound: !1,
      isVerticalBound: !1,
      isHorizontalBound: !1,
      offset: [0, 0]
    };
  var l = s.left, u = s.top, d = s.width, f = s.height, c = [[l, u], [l, u + f]], v = [[l, u], [l + d, u]], g = [[l + d, u], [l + d, u + f]], h = [[l, u + f], [l + d, u + f]];
  if (Ll([
    [l, u],
    [l + d, u],
    [l, u + f],
    [l + d, u + f]
  ], r, n))
    return {
      isAllBound: !1,
      isBound: !1,
      isVerticalBound: !1,
      isHorizontalBound: !1,
      offset: [0, 0]
    };
  var m = qe(r, o, v, a), b = qe(r, o, h, a), x = qe(r, o, c, i), C = qe(r, o, g, i), w = m.isBound && b.isBound, M = m.isBound || b.isBound, S = x.isBound && C.isBound, E = x.isBound || C.isBound, T = Or(m.offset, b.offset), R = Or(x.offset, C.offset), $ = [0, 0], _ = !1, B = !1;
  return Y(R) < Y(T) ? ($ = [T, 0], _ = M, B = w) : ($ = [0, R], _ = E, B = S), {
    isAllBound: B,
    isVerticalBound: M,
    isHorizontalBound: E,
    isBound: _,
    offset: $
  };
}
function qe(t, e, r, n, a, i) {
  var o = O(e, 2), s = o[0], l = o[1], u = t[0], d = r[0], f = r[1], c = ia(f[1] - d[1]), v = ia(f[0] - d[0]), g = l, h = s, m = -s / l;
  if (v) {
    if (!c) {
      if (i && !g)
        return {
          isBound: !1,
          offset: 0
        };
      if (h) {
        var w = (d[1] - u[1]) / m + u[0];
        return Ho(w, d[0], f[0], n, a);
      } else {
        var x = d[1] - u[1], C = Y(x) <= (a || 0);
        return {
          isBound: C,
          offset: C ? x : 0
        };
      }
    }
  } else {
    if (i && !h)
      return {
        isBound: !1,
        offset: 0
      };
    if (g) {
      var b = m * (d[0] - u[0]) + u[1];
      return Ho(b, d[1], f[1], n, a);
    } else {
      var x = d[0] - u[0], C = Y(x) <= (a || 0);
      return {
        isBound: C,
        offset: C ? x : 0
      };
    }
  }
  return {
    isBound: !1,
    offset: 0
  };
}
function Fl(t, e, r) {
  return e.map(function(n) {
    var a = Hf(t, n), i = a.isBound, o = a.offset, s = a.isVerticalBound, l = a.isHorizontalBound, u = n.multiple, d = Ae({
      datas: r,
      distX: o[0],
      distY: o[1]
    }).map(function(f, c) {
      return f * (u[c] ? 2 / u[c] : 0);
    });
    return {
      sign: u,
      isBound: i,
      isVerticalBound: s,
      isHorizontalBound: l,
      isSnap: !1,
      offset: d
    };
  });
}
function Vf(t, e, r) {
  var n, a = Wi(t, e, [0, 0], !1).map(function(c) {
    return I(I({}, c), { multiple: c.multiple.map(function(v) {
      return Y(v) * 2;
    }) });
  }), i = Fl(t, a, r), o = ea(i, 0), s = ea(i, 1), l = 0, u = 0, d = o.isVerticalBound || s.isVerticalBound, f = o.isHorizontalBound || s.isHorizontalBound;
  return (d || f) && (n = O(vf({
    datas: r,
    distX: -o.offset[0],
    distY: -s.offset[1]
  }), 2), l = n[0], u = n[1]), {
    vertical: {
      isBound: d,
      offset: l
    },
    horizontal: {
      isBound: f,
      offset: u
    }
  };
}
function Wf(t, e) {
  var r = [], n = t[0], a = t[1];
  return n && a ? r.push([[0, a * 2], t, [-n, a]], [[n * 2, 0], t, [n, -a]]) : n ? (r.push([[n * 2, 0], [n, 1], [n, -1]]), e && r.push([[0, -1], [n, -1], [-n, -1]], [[0, 1], [n, 1], [-n, 1]])) : a ? (r.push([[0, a * 2], [1, a], [-1, a]]), e && r.push([[-1, 0], [-1, a], [-1, -a]], [[1, 0], [1, a], [1, -a]])) : r.push([[-1, 0], [-1, -1], [-1, 1]], [[1, 0], [1, -1], [1, 1]], [[0, -1], [-1, -1], [1, -1]], [[0, 1], [-1, 1], [1, 1]]), r;
}
function Wi(t, e, r, n) {
  var a = t.state, i = a.allMatrix, o = a.is3d, s = gr(i, 100, 100, o ? 4 : 3), l = Kt(s, [0, 0]);
  return Wf(r, n).map(function(u) {
    var d = O(u, 3), f = d[0], c = d[1], v = d[2], g = [
      Kt(s, c),
      Kt(s, v)
    ], h = Gf(g), m = Nl(l, g), b = m.vertical, x = m.horizontal, C = Vi(l, g) <= 0;
    return {
      multiple: f,
      centerSign: C,
      verticalSign: b,
      horizontalSign: x,
      lineConstants: h,
      line: [
        Kt(e, c),
        Kt(e, v)
      ]
    };
  });
}
function Vo(t, e, r, n) {
  var a = n ? t.map(function(i) {
    return hn(i, n);
  }) : t;
  return [
    [a[0], a[1]],
    [a[1], a[3]],
    [a[3], a[2]],
    [a[2], a[0]]
  ].some(function(i) {
    var o = Vi(r, i) <= 0;
    return !Ll(e, i, o);
  });
}
function Yf(t) {
  var e = O(t, 2), r = e[0], n = e[1], a = n[0] - r[0], i = n[1] - r[1];
  if (!a)
    return Y(r[0]);
  if (!i)
    return Y(r[1]);
  var o = i / a;
  return Y((-o * r[0] + r[1]) / Math.sqrt(Math.pow(o, 2) + 1));
}
function Xf(t) {
  var e = O(t, 2), r = e[0], n = e[1], a = n[0] - r[0], i = n[1] - r[1];
  if (!a)
    return [r[0], 0];
  if (!i)
    return [0, r[1]];
  var o = i / a, s = -o * r[0] + r[1];
  return [
    -s / (o + 1 / o),
    s / (o * o + 1)
  ];
}
function jf(t, e, r, n, a) {
  var i = t.props.innerBounds, o = a * Math.PI / 180;
  if (!i)
    return [];
  var s = i.left, l = i.top, u = i.width, d = i.height, f = s - n[0], c = s + u - n[0], v = l - n[1], g = l + d - n[1], h = [
    [f, v],
    [c, v],
    [f, g],
    [c, g]
  ], m = Kt(r, [0, 0]);
  if (!Vo(r, h, m, 0))
    return [];
  var b = [], x = h.map(function(C) {
    return [
      ye(C),
      Vt([0, 0], C)
    ];
  });
  return [
    [r[0], r[1]],
    [r[1], r[3]],
    [r[3], r[2]],
    [r[2], r[0]]
  ].forEach(function(C) {
    var w = Vt([0, 0], Xf(C)), M = Yf(C);
    b.push.apply(b, K([], O(x.filter(function(S) {
      var E = O(S, 1), T = E[0];
      return T && M <= T;
    }).map(function(S) {
      var E = O(S, 2), T = E[0], R = E[1], $ = Math.acos(T ? M / T : 0), _ = R + $, B = R - $;
      return [
        o + _ - w,
        o + B - w
      ];
    }).reduce(function(S, E) {
      return S.push.apply(S, K([], O(E), !1)), S;
    }, []).filter(function(S) {
      return !Vo(e, h, m, S);
    }).map(function(S) {
      return Ct(S * 180 / Math.PI, oe);
    })), !1));
  }), b;
}
function qf(t) {
  var e = t.props.innerBounds, r = Sr();
  if (!e)
    return {
      boundMap: r,
      vertical: [],
      horizontal: []
    };
  var n = t.getRect(), a = n.pos1, i = n.pos2, o = n.pos3, s = n.pos4, l = [a, i, o, s], u = Kt(l, [0, 0]), d = e.left, f = e.top, c = e.width, v = e.height, g = [[d, f], [d, f + v]], h = [[d, f], [d + c, f]], m = [[d + c, f], [d + c, f + v]], b = [[d, f + v], [d + c, f + v]], x = Wi(t, l, [0, 0], !1), C = [], w = [];
  return x.forEach(function(M) {
    var S = M.line, E = M.lineConstants, T = Nl(u, S), R = T.horizontal, $ = T.vertical, _ = qe(S, E, h, $, 1, !0), B = qe(S, E, b, $, 1, !0), A = qe(S, E, g, R, 1, !0), G = qe(S, E, m, R, 1, !0);
    _.isBound && !r.top && (C.push(f), r.top = !0), B.isBound && !r.bottom && (C.push(f + v), r.bottom = !0), A.isBound && !r.left && (w.push(d), r.left = !0), G.isBound && !r.right && (w.push(d + c), r.right = !0);
  }), {
    boundMap: r,
    horizontal: C,
    vertical: w
  };
}
function Uf(t, e, r, n) {
  var a = e[0] - t[0], i = e[1] - t[1];
  if (Y(a) < Yt && (a = 0), Y(i) < Yt && (i = 0), !a)
    return n ? [0, 0] : [0, r];
  if (!i)
    return n ? [r, 0] : [0, 0];
  var o = i / a, s = t[1] - o * t[0];
  if (n) {
    var l = o * (e[0] + r) + s;
    return [r, l - e[1]];
  } else {
    var u = (e[1] + r - s) / o;
    return [u - e[0], r];
  }
}
function ci(t, e, r, n, a) {
  var i = Uf(t, e, r, n);
  if (!i)
    return {
      isOutside: !1,
      offset: [0, 0]
    };
  var o = Ne(t, e), s = Ne(i, t), l = Ne(i, e), u = s > o || l > o, d = O(Ae({
    datas: a,
    distX: i[0],
    distY: i[1]
  }), 2), f = d[0], c = d[1];
  return {
    offset: [f, c],
    isOutside: u
  };
}
function ra(t, e) {
  return t.isBound ? t.offset : e.isSnap ? di(e).offset : 0;
}
function Kf(t, e, r, n, a) {
  var i = O(e, 2), o = i[0], s = i[1], l = O(r, 2), u = l[0], d = l[1], f = O(n, 2), c = f[0], v = f[1], g = O(a, 2), h = g[0], m = g[1], b = -h, x = -m;
  if (t && o && s) {
    b = 0, x = 0;
    var C = [];
    if (u && d ? C.push([0, m], [h, 0]) : u ? C.push([h, 0]) : d ? C.push([0, m]) : c && v ? C.push([0, m], [h, 0]) : c ? C.push([h, 0]) : v && C.push([0, m]), C.length) {
      C.sort(function(E, T) {
        return ye(gt([o, s], E)) - ye(gt([o, s], T));
      });
      var w = C[0];
      if (w[0] && Y(o) > Yt)
        b = -w[0], x = s * Y(o + b) / Y(o) - s;
      else if (w[1] && Y(s) > Yt) {
        var M = s;
        x = -w[1], b = o * Y(s + x) / Y(M) - o;
      }
      if (t && d && u)
        if (Y(b) > Yt && Y(b) < Y(h)) {
          var S = Y(h) / Y(b);
          b *= S, x *= S;
        } else if (Y(x) > Yt && Y(x) < Y(m)) {
          var S = Y(m) / Y(x);
          b *= S, x *= S;
        } else
          b = Or(-h, b), x = Or(-m, x);
    }
  } else
    b = o || u ? -h : 0, x = s || d ? -m : 0;
  return [b, x];
}
function Zf(t, e, r, n, a, i) {
  if (!Lr(t, "draggable"))
    return [
      {
        isSnap: !1,
        isBound: !1,
        offset: 0
      },
      {
        isSnap: !1,
        isBound: !1,
        offset: 0
      }
    ];
  var o = ji(i.absolutePoses, [e, r]), s = me(o), l = s.left, u = s.right, d = s.top, f = s.bottom, c = {
    horizontal: o.map(function(G) {
      return G[1];
    }),
    vertical: o.map(function(G) {
      return G[0];
    })
  }, v = Fi(t.props.snapDirections), g = Hi(v, {
    left: l,
    right: u,
    top: d,
    bottom: f,
    center: (l + u) / 2,
    middle: (d + f) / 2
  }), h = ya(t, a, g, c), m = h.vertical, b = h.horizontal, x = Vf(t, o, i), C = x.vertical, w = x.horizontal, M = m.isSnap, S = b.isSnap, E = m.isBound || C.isBound, T = b.isBound || w.isBound, R = Or(m.offset, C.offset), $ = Or(b.offset, w.offset), _ = O(Kf(n, [e, r], [E, T], [M, S], [R, $]), 2), B = _[0], A = _[1];
  return [
    {
      isBound: E,
      isSnap: M,
      offset: B
    },
    {
      isBound: T,
      isSnap: S,
      offset: A
    }
  ];
}
function ya(t, e, r, n) {
  n === void 0 && (n = r);
  var a = Li(ha(t), n.vertical, n.horizontal), i = a.horizontal, o = a.vertical, s = e ? {
    horizontal: { isSnap: !1, index: -1 },
    vertical: { isSnap: !1, index: -1 }
  } : ma(t, r.vertical, r.horizontal, void 0, void 0, void 0, void 0), l = s.horizontal, u = s.vertical, d = ra(i[0], l), f = ra(o[0], u), c = Y(d), v = Y(f);
  return {
    horizontal: {
      isBound: i[0].isBound,
      isSnap: l.isSnap,
      snapIndex: l.index,
      offset: d,
      dist: c,
      bounds: i,
      snap: l
    },
    vertical: {
      isBound: o[0].isBound,
      isSnap: u.isSnap,
      snapIndex: u.index,
      offset: f,
      dist: v,
      bounds: o,
      snap: u
    }
  };
}
function Wo(t, e, r, n, a, i, o) {
  o === void 0 && (o = [1, 1]);
  var s = Li(e, r, n), l = s.horizontal, u = s.vertical, d = zl(t, r, n, [], [], a, i, o), f = d.horizontal, c = d.vertical, v = ra(l[0], f), g = ra(u[0], c), h = Y(v), m = Y(g);
  return {
    horizontal: {
      isBound: l[0].isBound,
      isSnap: f.isSnap,
      snapIndex: f.index,
      offset: v,
      dist: h,
      bounds: l,
      snap: f
    },
    vertical: {
      isBound: u[0].isBound,
      isSnap: c.isSnap,
      snapIndex: c.index,
      offset: g,
      dist: m,
      bounds: u,
      snap: c
    }
  };
}
function Jf(t, e, r, n) {
  var a = Vt(t, e) / Math.PI * 180, i = r.vertical, o = i.isBound, s = i.isSnap, l = i.dist, u = r.horizontal, d = u.isBound, f = u.isSnap, c = u.dist, v = a % 180, g = v < 3 || v > 177, h = v > 87 && v < 93;
  return c < l && (o || s && !h && (!n || !g)) ? "vertical" : d || f && !g && (!n || !h) ? "horizontal" : "";
}
function Qf(t, e, r, n, a, i) {
  return r.map(function(o) {
    var s = O(o, 2), l = s[0], u = s[1], d = Kt(e, l), f = Kt(e, u), c = n ? tv(t, d, f, a) : ya(t, a, {
      vertical: [f[0]],
      horizontal: [f[1]]
    }), v = c.horizontal, g = v.offset, h = v.isBound, m = v.isSnap, b = c.vertical, x = b.offset, C = b.isBound, w = b.isSnap, M = gt(u, l);
    if (!x && !g)
      return {
        isBound: C || h,
        isSnap: w || m,
        sign: M,
        offset: [0, 0]
      };
    var S = Jf(d, f, c, n);
    if (!S)
      return {
        sign: M,
        isBound: !1,
        isSnap: !1,
        offset: [0, 0]
      };
    var E = S === "vertical", T = [0, 0];
    return !n && Y(u[0]) === 1 && Y(u[1]) === 1 && l[0] !== u[0] && l[1] !== u[1] ? T = Ae({
      datas: i,
      distX: -x,
      distY: -g
    }) : T = ci(d, f, -(E ? x : g), E, i).offset, T = T.map(function(R, $) {
      return R * (M[$] ? 2 / M[$] : 0);
    }), {
      sign: M,
      isBound: E ? C : h,
      isSnap: E ? w : m,
      offset: T
    };
  });
}
function Yo(t, e) {
  return t.isBound ? t.offset : e.isSnap ? e.offset : 0;
}
function tv(t, e, r, n) {
  var a = $f(t, e, r), i = a.horizontal, o = a.vertical, s = n ? {
    horizontal: { isSnap: !1 },
    vertical: { isSnap: !1 }
  } : Nf(t, e, r), l = s.horizontal, u = s.vertical, d = Yo(i, l), f = Yo(o, u), c = Y(d), v = Y(f);
  return {
    horizontal: {
      isBound: i.isBound,
      isSnap: l.isSnap,
      offset: d,
      dist: c
    },
    vertical: {
      isBound: o.isBound,
      isSnap: u.isSnap,
      offset: f,
      dist: v
    }
  };
}
function ev(t, e, r, n, a) {
  var i = [-r[0], -r[1]], o = t.state, s = o.width, l = o.height, u = t.props.bounds, d = 1 / 0, f = 1 / 0;
  if (u) {
    var c = [
      [r[0], -r[1]],
      [-r[0], r[1]]
    ], v = u.left, g = v === void 0 ? -1 / 0 : v, h = u.top, m = h === void 0 ? -1 / 0 : h, b = u.right, x = b === void 0 ? 1 / 0 : b, C = u.bottom, w = C === void 0 ? 1 / 0 : C;
    c.forEach(function(M) {
      var S = M[0] !== i[0], E = M[1] !== i[1], T = Kt(e, M), R = Vt(n, T) * 360 / Math.PI;
      if (E) {
        var $ = T.slice();
        (Y(R - 360) < 2 || Y(R - 180) < 2) && ($[1] = n[1]);
        var _ = ci(n, $, (n[1] < T[1] ? w : m) - T[1], !1, a), B = O(_.offset, 2), A = B[1], G = _.isOutside;
        isNaN(A) || (f = l + (G ? 1 : -1) * Y(A));
      }
      if (S) {
        var $ = T.slice();
        (Y(R - 90) < 2 || Y(R - 270) < 2) && ($[0] = n[0]);
        var N = ci(n, $, (n[0] < T[0] ? x : g) - T[0], !0, a), W = O(N.offset, 1), X = W[0], V = N.isOutside;
        isNaN(X) || (d = s + (V ? 1 : -1) * Y(X));
      }
    });
  }
  return {
    maxWidth: d,
    maxHeight: f
  };
}
var ne = {
  name: "draggable",
  props: [
    "draggable",
    "throttleDrag",
    "throttleDragRotate",
    "hideThrottleDragRotateLine",
    "startDragRotate",
    "edgeDraggable"
  ],
  events: [
    "dragStart",
    "drag",
    "dragEnd",
    "dragGroupStart",
    "dragGroup",
    "dragGroupEnd"
  ],
  requestStyle: function() {
    return ["left", "top", "right", "bottom"];
  },
  requestChildStyle: function() {
    return ["left", "top", "right", "bottom"];
  },
  render: function(t, e) {
    var r = t.props, n = r.hideThrottleDragRotateLine, a = r.throttleDragRotate, i = r.zoom, o = t.getState(), s = o.dragInfo, l = o.beforeOrigin;
    if (n || !a || !s)
      return [];
    var u = s.dist;
    if (!u[0] && !u[1])
      return [];
    var d = ye(u), f = Vt(u, [0, 0]);
    return [e.createElement("div", { className: pt("line", "horizontal", "dragline", "dashed"), key: "dragRotateGuideline", style: {
      width: "".concat(d, "px"),
      transform: "translate(".concat(l[0], "px, ").concat(l[1], "px) rotate(").concat(f, "rad) scaleY(").concat(i, ")")
    } })];
  },
  dragStart: function(t, e) {
    var r = e.datas, n = e.parentEvent, a = e.parentGesto, i = t.state, o = i.gestos, s = i.style;
    if (o.draggable)
      return !1;
    o.draggable = a || t.targetGesto, r.datas = {}, r.left = parseFloat(s.left || "") || 0, r.top = parseFloat(s.top || "") || 0, r.bottom = parseFloat(s.bottom || "") || 0, r.right = parseFloat(s.right || "") || 0, r.startValue = [0, 0], pr(t, e), ga(t, e, "translate"), xv(t, r), r.prevDist = [0, 0], r.prevBeforeDist = [0, 0], r.isDrag = !1, r.deltaOffset = [0, 0];
    var l = Et(t, e, I({ set: function(d) {
      r.startValue = d;
    } }, pa(t, e))), u = n || it(t, "onDragStart", l);
    return u !== !1 ? (r.isDrag = !0, t.state.dragInfo = {
      startRect: t.getRect(),
      dist: [0, 0]
    }) : (o.draggable = null, r.isPinch = !1), r.isDrag ? l : !1;
  },
  drag: function(t, e) {
    if (e) {
      fa(t, e, "translate");
      var r = e.datas, n = e.parentEvent, a = e.parentFlag, i = e.isPinch, o = e.deltaOffset, s = e.useSnap, l = e.isRequest, u = e.isGroup, d = e.parentThrottleDrag, f = e.distX, c = e.distY, v = r.isDrag, g = r.prevDist, h = r.prevBeforeDist, m = r.startValue;
      if (v) {
        o && (f += o[0], c += o[1]);
        var b = t.props, x = b.parentMoveable, C = u ? 0 : b.throttleDrag || d || 0, w = n ? 0 : b.throttleDragRotate || 0, M = 0, S = !1, E = !1, T = !1, R = !1;
        if (!n && w > 0 && (f || c)) {
          var $ = b.startDragRotate || 0, _ = Ct($ + Vt([0, 0], [f, c]) * 180 / Math.PI, w) - $, B = c * Math.abs(Math.cos((_ - 90) / 180 * Math.PI)), A = f * Math.abs(Math.cos(_ / 180 * Math.PI)), G = ye([A, B]);
          M = _ * Math.PI / 180, f = G * Math.cos(M), c = G * Math.sin(M);
        }
        if (!i && !n && !a) {
          var N = O(Zf(t, f, c, w, !s && l || o, r), 2), W = N[0], X = N[1];
          S = W.isSnap, E = W.isBound, T = X.isSnap, R = X.isBound;
          var V = W.offset, j = X.offset;
          f += V, c += j;
        }
        var U = $t(wl({ datas: r, distX: f, distY: c }), m), F = $t(ff({ datas: r, distX: f, distY: c }), m);
        Do(F, oe), Do(U, oe), w || (!S && !E && (F[0] = Ct(F[0], C), U[0] = Ct(U[0], C)), !T && !R && (F[1] = Ct(F[1], C), U[1] = Ct(U[1], C)));
        var rt = gt(U, m), et = gt(F, m), J = gt(et, g), nt = gt(rt, h);
        r.prevDist = et, r.prevBeforeDist = rt, r.passDelta = J, r.passDist = et;
        var tt = r.left + rt[0], Z = r.top + rt[1], vt = r.right - rt[0], xt = r.bottom - rt[1], Mt = va(r, "translate(".concat(F[0], "px, ").concat(F[1], "px)"), "translate(".concat(et[0], "px, ").concat(et[1], "px)"));
        if (Gi(e, Mt), t.state.dragInfo.dist = n ? [0, 0] : et, !(!n && !x && J.every(function(ct) {
          return !ct;
        }) && nt.some(function(ct) {
          return !ct;
        }))) {
          var Q = t.state, ut = Q.width, Tt = Q.height, yt = Et(t, e, I({ transform: Mt, dist: et, delta: J, translate: F, beforeDist: rt, beforeDelta: nt, beforeTranslate: U, left: tt, top: Z, right: vt, bottom: xt, width: ut, height: Tt, isPinch: i }, ie({
            transform: Mt
          }, e)));
          return !n && it(t, "onDrag", yt), yt;
        }
      }
    }
  },
  dragAfter: function(t, e) {
    var r = e.datas, n = r.deltaOffset;
    return n[0] || n[1] ? (r.deltaOffset = [0, 0], this.drag(t, I(I({}, e), { deltaOffset: n }))) : !1;
  },
  dragEnd: function(t, e) {
    var r = e.parentEvent, n = e.datas;
    if (t.state.dragInfo = null, !!n.isDrag) {
      n.isDrag = !1;
      var a = ve(t, e, {});
      return !r && it(t, "onDragEnd", a), a;
    }
  },
  dragGroupStart: function(t, e) {
    var r, n, a = e.datas, i = e.clientX, o = e.clientY, s = this.dragStart(t, e);
    if (!s)
      return !1;
    var l = La(t, this, "dragStart", [
      i || 0,
      o || 0
    ], e, !1, "draggable"), u = l.childEvents, d = l.eventParams, f = I(I({}, s), { targets: t.props.targets, events: d }), c = it(t, "onDragGroupStart", f);
    a.isDrag = c !== !1;
    var v = (n = (r = u[0]) === null || r === void 0 ? void 0 : r.datas.startValue) !== null && n !== void 0 ? n : [0, 0];
    return a.throttleOffset = [v[0] % 1, v[1] % 1], a.isDrag ? s : !1;
  },
  dragGroup: function(t, e) {
    var r = e.datas;
    if (r.isDrag) {
      var n = this.drag(t, I(I({}, e), { parentThrottleDrag: t.props.throttleDrag })), a = e.datas.passDelta, i = La(t, this, "drag", a, e, !1, "draggable").eventParams;
      if (n) {
        var o = I({ targets: t.props.targets, events: i }, n);
        return it(t, "onDragGroup", o), o;
      }
    }
  },
  dragGroupEnd: function(t, e) {
    var r = e.isDrag, n = e.datas;
    if (n.isDrag) {
      this.dragEnd(t, e);
      var a = La(t, this, "dragEnd", [0, 0], e, !1, "draggable").eventParams;
      return it(t, "onDragGroupEnd", ve(t, e, {
        targets: t.props.targets,
        events: a
      })), r;
    }
  },
  /**
       * @method Moveable.Draggable#request
       * @param {object} [e] - the draggable's request parameter
       * @param {number} [e.x] - x position
       * @param {number} [e.y] - y position
       * @param {number} [e.deltaX] - X number to move
       * @param {number} [e.deltaY] - Y number to move
       * @return {Moveable.Requester} Moveable Requester
       * @example
  
       * // Instantly Request (requestStart - request - requestEnd)
       * // Use Relative Value
       * moveable.request("draggable", { deltaX: 10, deltaY: 10 }, true);
       * // Use Absolute Value
       * moveable.request("draggable", { x: 200, y: 100 }, true);
       *
       * // requestStart
       * const requester = moveable.request("draggable");
       *
       * // request
       * // Use Relative Value
       * requester.request({ deltaX: 10, deltaY: 10 });
       * requester.request({ deltaX: 10, deltaY: 10 });
       * requester.request({ deltaX: 10, deltaY: 10 });
       * // Use Absolute Value
       * moveable.request("draggable", { x: 200, y: 100 });
       * moveable.request("draggable", { x: 220, y: 100 });
       * moveable.request("draggable", { x: 240, y: 100 });
       *
       * // requestEnd
       * requester.requestEnd();
       */
  request: function(t) {
    var e = {}, r = t.getRect(), n = 0, a = 0, i = !1;
    return {
      isControl: !1,
      requestStart: function(o) {
        return i = o.useSnap, { datas: e, useSnap: i };
      },
      request: function(o) {
        return "x" in o ? n = o.x - r.left : "deltaX" in o && (n += o.deltaX), "y" in o ? a = o.y - r.top : "deltaY" in o && (a += o.deltaY), { datas: e, distX: n, distY: a, useSnap: i };
      },
      requestEnd: function() {
        return { datas: e, isDrag: !0, useSnap: i };
      }
    };
  },
  unset: function(t) {
    t.state.gestos.draggable = null, t.state.dragInfo = null;
  }
};
function Hl(t, e) {
  var r = Kt(t, e), n = [0, 0];
  return {
    fixedPosition: r,
    fixedDirection: e,
    fixedOffset: n
  };
}
function rv(t, e) {
  var r = t.allMatrix, n = t.is3d, a = t.width, i = t.height, o = n ? 4 : 3, s = [
    a / 2 * (1 + e[0]),
    i / 2 * (1 + e[1])
  ], l = Nt(r, s, o), u = [0, 0];
  return {
    fixedPosition: l,
    fixedDirection: e,
    fixedOffset: u
  };
}
function Vl(t, e) {
  var r = t.allMatrix, n = t.is3d, a = t.width, i = t.height, o = n ? 4 : 3, s = xf(e, a, i), l = Nt(r, e, o), u = [
    a ? 0 : e[0],
    i ? 0 : e[1]
  ];
  return {
    fixedPosition: l,
    fixedDirection: s,
    fixedOffset: u
  };
}
var Xo = Ki("resizable"), fi = {
  name: "resizable",
  ableGroup: "size",
  canPinch: !0,
  props: [
    "resizable",
    "throttleResize",
    "renderDirections",
    "displayAroundControls",
    "keepRatio",
    "resizeFormat",
    "keepRatioFinally",
    "edge",
    "checkResizableError"
  ],
  events: [
    "resizeStart",
    "beforeResize",
    "resize",
    "resizeEnd",
    "resizeGroupStart",
    "beforeResizeGroup",
    "resizeGroup",
    "resizeGroupEnd"
  ],
  render: Rl("resizable"),
  dragControlCondition: Xo,
  viewClassName: Ui("resizable"),
  dragControlStart: function(t, e) {
    var r, n = e.inputEvent, a = e.isPinch, i = e.isGroup, o = e.parentDirection, s = e.parentGesto, l = e.datas, u = e.parentFixedDirection, d = e.parentEvent, f = ru(o, a, n, l), c = t.state, v = c.target, g = c.width, h = c.height, m = c.gestos;
    if (!f || !v || m.resizable)
      return !1;
    m.resizable = s || t.controlGesto, !a && pr(t, e), l.datas = {}, l.direction = f, l.startOffsetWidth = g, l.startOffsetHeight = h, l.prevWidth = 0, l.prevHeight = 0, l.minSize = [0, 0], l.startWidth = c.inlineCSSWidth || c.cssWidth, l.startHeight = c.inlineCSSHeight || c.cssHeight, l.maxSize = [1 / 0, 1 / 0], i || (l.minSize = [
      c.minOffsetWidth,
      c.minOffsetHeight
    ], l.maxSize = [
      c.maxOffsetWidth,
      c.maxOffsetHeight
    ]);
    var b = t.props.transformOrigin || "% %";
    l.transformOrigin = ue(b) ? b.split(" ") : b, l.startOffsetMatrix = c.offsetMatrix, l.startTransformOrigin = c.transformOrigin, l.isWidth = (r = e?.parentIsWidth) !== null && r !== void 0 ? r : !f[0] && !f[1] || f[0] || !f[1];
    function x(R) {
      l.ratio = R && isFinite(R) ? R : 0;
    }
    l.startPositions = be(t.state);
    function C(R) {
      var $ = Hl(l.startPositions, R);
      l.fixedDirection = $.fixedDirection, l.fixedPosition = $.fixedPosition, l.fixedOffset = $.fixedOffset;
    }
    function w(R) {
      var $ = Vl(t.state, R);
      l.fixedDirection = $.fixedDirection, l.fixedPosition = $.fixedPosition, l.fixedOffset = $.fixedOffset;
    }
    function M(R) {
      l.minSize = [
        Ot("".concat(R[0]), 0) || 0,
        Ot("".concat(R[1]), 0) || 0
      ];
    }
    function S(R) {
      var $ = [
        R[0] || 1 / 0,
        R[1] || 1 / 0
      ];
      (!kr($[0]) || isFinite($[0])) && ($[0] = Ot("".concat($[0]), 0) || 1 / 0), (!kr($[1]) || isFinite($[1])) && ($[1] = Ot("".concat($[1]), 0) || 1 / 0), l.maxSize = $;
    }
    x(g / h), C(u || [-f[0], -f[1]]), l.setFixedDirection = C, l.setFixedPosition = w, l.setMin = M, l.setMax = S;
    var E = Et(t, e, {
      direction: f,
      startRatio: l.ratio,
      set: function(R) {
        var $ = O(R, 2), _ = $[0], B = $[1];
        l.startWidth = _, l.startHeight = B;
      },
      setMin: M,
      setMax: S,
      setRatio: x,
      setFixedDirection: C,
      setFixedPosition: w,
      setOrigin: function(R) {
        l.transformOrigin = R;
      },
      dragStart: ne.dragStart(t, new $r().dragStart([0, 0], e))
    }), T = d || it(t, "onResizeStart", E);
    return l.startFixedDirection = l.fixedDirection, l.startFixedPosition = l.fixedPosition, T !== !1 && (l.isResize = !0, t.state.snapRenderInfo = {
      request: e.isRequest,
      direction: f
    }), l.isResize ? E : !1;
  },
  dragControl: function(t, e) {
    var r, n = e.datas, a = e.parentFlag, i = e.isPinch, o = e.parentKeepRatio, s = e.dragClient, l = e.parentDist, u = e.useSnap, d = e.isRequest, f = e.isGroup, c = e.parentEvent, v = e.resolveMatrix, g = n.isResize, h = n.transformOrigin, m = n.startWidth, b = n.startHeight, x = n.prevWidth, C = n.prevHeight, w = n.minSize, M = n.maxSize, S = n.ratio, E = n.startOffsetWidth, T = n.startOffsetHeight, R = n.isWidth;
    if (!g)
      return;
    if (v) {
      var $ = t.state.is3d, _ = n.startOffsetMatrix, B = n.startTransformOrigin, A = $ ? 4 : 3, G = ln(Qn(e)), N = Math.sqrt(G.length);
      A !== N && (G = Me(G, N, A));
      var W = Cn(_, G, B, A), X = gr(W, E, T, A);
      n.startPositions = X, n.nextTargetMatrix = G, n.nextAllMatrix = W;
    }
    var V = vr(t.props, "resizable"), j = V.resizeFormat, U = V.throttleResize, F = U === void 0 ? a ? 0 : 1 : U, rt = V.parentMoveable, et = V.keepRatioFinally, J = n.direction, nt = J, tt = 0, Z = 0;
    !J[0] && !J[1] && (nt = [1, 1]);
    var vt = S && (o ?? V.keepRatio) || !1;
    function xt() {
      var Lt = n.fixedDirection, Ht = lu(nt, vt, n, e);
      tt = Ht.distWidth, Z = Ht.distHeight;
      var fe = nt[0] - Lt[0] || vt ? Math.max(E + tt, oe) : E, Zt = nt[1] - Lt[1] || vt ? Math.max(T + Z, oe) : T;
      return vt && E && T && (R ? Zt = fe / S : fe = Zt * S), [fe, Zt];
    }
    var Mt = O(xt(), 2), Q = Mt[0], ut = Mt[1];
    c || (n.setFixedDirection(n.fixedDirection), it(t, "onBeforeResize", Et(t, e, {
      startFixedDirection: n.startFixedDirection,
      startFixedPosition: n.startFixedPosition,
      setFixedDirection: function(Lt) {
        var Ht;
        return n.setFixedDirection(Lt), Ht = O(xt(), 2), Q = Ht[0], ut = Ht[1], [Q, ut];
      },
      setFixedPosition: function(Lt) {
        var Ht;
        return n.setFixedPosition(Lt), Ht = O(xt(), 2), Q = Ht[0], ut = Ht[1], [Q, ut];
      },
      boundingWidth: Q,
      boundingHeight: ut,
      setSize: function(Lt) {
        var Ht;
        Ht = O(Lt, 2), Q = Ht[0], ut = Ht[1];
      }
    }, !0)));
    var Tt = s;
    s || (!a && i ? Tt = Df(t, [0, 0]) : Tt = n.fixedPosition);
    var yt = [0, 0];
    i || (yt = yv(t, Q, ut, J, Tt, !u && d, n)), l && (!l[0] && (yt[0] = 0), !l[1] && (yt[1] = 0));
    function ct() {
      var Lt;
      j && (Lt = O(j([Q, ut]), 2), Q = Lt[0], ut = Lt[1]), Q = Ct(Q, F), ut = Ct(ut, F);
    }
    if (vt) {
      nt[0] && nt[1] && yt[0] && yt[1] && (Y(yt[0]) > Y(yt[1]) ? yt[1] = 0 : yt[0] = 0);
      var wt = !yt[0] && !yt[1];
      wt && ct(), nt[0] && !nt[1] || yt[0] && !yt[1] || wt && R ? (Q += yt[0], ut = Q / S) : (!nt[0] && nt[1] || !yt[0] && yt[1] || wt && !R) && (ut += yt[1], Q = ut * S);
    } else
      Q += yt[0], ut += yt[1], Q = Math.max(0, Q), ut = Math.max(0, ut);
    r = O(As([Q, ut], w, M, vt ? S : !1), 2), Q = r[0], ut = r[1], ct(), vt && (f || et) && (R ? ut = Q / S : Q = ut * S), tt = Q - E, Z = ut - T;
    var L = [tt - x, Z - C];
    n.prevWidth = tt, n.prevHeight = Z;
    var Dt = Sf(t, Q, ut, Tt, h, n);
    if (!(!rt && L.every(function(Lt) {
      return !Lt;
    }) && Dt.every(function(Lt) {
      return !Lt;
    }))) {
      var mt = ne.drag(t, xn(e, t.state, Dt, !!i, !1, "draggable")), Pt = mt.transform, Bt = m + tt, Jt = b + Z, jt = Et(t, e, I({ width: Bt, height: Jt, offsetWidth: Math.round(Q), offsetHeight: Math.round(ut), startRatio: S, boundingWidth: Q, boundingHeight: ut, direction: J, dist: [tt, Z], delta: L, isPinch: !!i, drag: mt }, au({
        style: {
          width: "".concat(Bt, "px"),
          height: "".concat(Jt, "px")
        },
        transform: Pt
      }, mt, e)));
      return !c && it(t, "onResize", jt), jt;
    }
  },
  dragControlAfter: function(t, e) {
    var r = e.datas, n = r.isResize, a = r.startOffsetWidth, i = r.startOffsetHeight, o = r.prevWidth, s = r.prevHeight;
    if (!(!n || t.props.checkResizableError === !1)) {
      var l = t.state, u = l.width, d = l.height, f = u - (a + o), c = d - (i + s), v = Y(f) > 3, g = Y(c) > 3;
      if (v && (r.startWidth += f, r.startOffsetWidth += f, r.prevWidth += f), g && (r.startHeight += c, r.startOffsetHeight += c, r.prevHeight += c), v || g)
        return this.dragControl(t, e);
    }
  },
  dragControlEnd: function(t, e) {
    var r = e.datas, n = e.parentEvent;
    if (r.isResize) {
      r.isResize = !1;
      var a = ve(t, e, {});
      return !n && it(t, "onResizeEnd", a), a;
    }
  },
  dragGroupControlCondition: Xo,
  dragGroupControlStart: function(t, e) {
    var r = e.datas, n = this.dragControlStart(t, I(I({}, e), { isGroup: !0 }));
    if (!n)
      return !1;
    var a = Ee(t, "resizable", e), i = r.startOffsetWidth, o = r.startOffsetHeight;
    function s() {
      var v = r.minSize;
      a.forEach(function(g) {
        var h = g.datas, m = h.minSize, b = h.startOffsetWidth, x = h.startOffsetHeight, C = i * (b ? m[0] / b : 0), w = o * (x ? m[1] / x : 0);
        v[0] = Math.max(v[0], C), v[1] = Math.max(v[1], w);
      });
    }
    function l() {
      var v = r.maxSize;
      a.forEach(function(g) {
        var h = g.datas, m = h.maxSize, b = h.startOffsetWidth, x = h.startOffsetHeight, C = i * (b ? m[0] / b : 0), w = o * (x ? m[1] / x : 0);
        v[0] = Math.min(v[0], C), v[1] = Math.min(v[1], w);
      });
    }
    var u = Le(t, this, "dragControlStart", e, function(v, g) {
      return ta(t, v, r, g);
    });
    s(), l();
    var d = function(v) {
      n.setFixedDirection(v), u.forEach(function(g, h) {
        g.setFixedDirection(v), ta(t, g.moveable, r, a[h]);
      });
    };
    r.setFixedDirection = d;
    var f = I(I({}, n), { targets: t.props.targets, events: u.map(function(v) {
      return I(I({}, v), { setMin: function(g) {
        v.setMin(g), s();
      }, setMax: function(g) {
        v.setMax(g), l();
      } });
    }), setFixedDirection: d, setMin: function(v) {
      n.setMin(v), s();
    }, setMax: function(v) {
      n.setMax(v), l();
    } }), c = it(t, "onResizeGroupStart", f);
    return r.isResize = c !== !1, r.isResize ? n : !1;
  },
  dragGroupControl: function(t, e) {
    var r = e.datas;
    if (r.isResize) {
      var n = vr(t.props, "resizable");
      xa(t, "onBeforeResize", function(v) {
        it(t, "onBeforeResizeGroup", Et(t, e, I(I({}, v), { targets: n.targets }), !0));
      });
      var a = this.dragControl(t, I(I({}, e), { isGroup: !0 }));
      if (a) {
        var i = a.boundingWidth, o = a.boundingHeight, s = a.dist, l = n.keepRatio, u = [
          i / (i - s[0]),
          o / (o - s[1])
        ], d = r.fixedPosition, f = Le(t, this, "dragControl", e, function(v, g) {
          var h = O(ee(mn(t.rotation / 180 * Math.PI, 3), [
            g.datas.originalX * u[0],
            g.datas.originalY * u[1],
            1
          ], 3), 2), m = h[0], b = h[1];
          return I(I({}, g), { parentDist: null, parentScale: u, dragClient: $t(d, [m, b]), parentKeepRatio: l });
        }), c = I({ targets: n.targets, events: f }, a);
        return it(t, "onResizeGroup", c), c;
      }
    }
  },
  dragGroupControlEnd: function(t, e) {
    var r = e.isDrag, n = e.datas;
    if (n.isResize) {
      this.dragControlEnd(t, e);
      var a = Le(t, this, "dragControlEnd", e), i = ve(t, e, {
        targets: t.props.targets,
        events: a
      });
      return it(t, "onResizeGroupEnd", i), r;
    }
  },
  /**
       * @method Moveable.Resizable#request
       * @param {Moveable.Resizable.ResizableRequestParam} e - the Resizable's request parameter
       * @return {Moveable.Requester} Moveable Requester
       * @example
  
       * // Instantly Request (requestStart - request - requestEnd)
       * // Use Relative Value
       * moveable.request("resizable", { deltaWidth: 10, deltaHeight: 10 }, true);
       *
       * // Use Absolute Value
       * moveable.request("resizable", { offsetWidth: 100, offsetHeight: 100 }, true);
       *
       * // requestStart
       * const requester = moveable.request("resizable");
       *
       * // request
       * // Use Relative Value
       * requester.request({ deltaWidth: 10, deltaHeight: 10 });
       * requester.request({ deltaWidth: 10, deltaHeight: 10 });
       * requester.request({ deltaWidth: 10, deltaHeight: 10 });
       *
       * // Use Absolute Value
       * moveable.request("resizable", { offsetWidth: 100, offsetHeight: 100 });
       * moveable.request("resizable", { offsetWidth: 110, offsetHeight: 100 });
       * moveable.request("resizable", { offsetWidth: 120, offsetHeight: 100 });
       *
       * // requestEnd
       * requester.requestEnd();
       */
  request: function(t) {
    var e = {}, r = 0, n = 0, a = !1, i = t.getRect();
    return {
      isControl: !0,
      requestStart: function(o) {
        var s;
        return a = o.useSnap, {
          datas: e,
          parentDirection: o.direction || [1, 1],
          parentIsWidth: (s = o?.horizontal) !== null && s !== void 0 ? s : !0,
          useSnap: a
        };
      },
      request: function(o) {
        return "offsetWidth" in o ? r = o.offsetWidth - i.offsetWidth : "deltaWidth" in o && (r += o.deltaWidth), "offsetHeight" in o ? n = o.offsetHeight - i.offsetHeight : "deltaHeight" in o && (n += o.deltaHeight), {
          datas: e,
          parentDist: [r, n],
          parentKeepRatio: o.keepRatio,
          useSnap: a
        };
      },
      requestEnd: function() {
        return { datas: e, isDrag: !0, useSnap: a };
      }
    };
  },
  unset: function(t) {
    t.state.gestos.resizable = null;
  }
};
function Fa(t, e, r, n, a) {
  var i = t.props.groupable, o = t.state, s = o.is3d ? 4 : 3, l = e.origin, u = Nt(
    t.state.rootMatrix,
    // TO-DO #710
    gt([l[0], l[1]], i ? [0, 0] : [o.left, o.top]),
    s
  ), d = $t([a.left, a.top], u);
  e.startAbsoluteOrigin = d, e.prevDeg = Vt(d, [r, n]) / Math.PI * 180, e.defaultDeg = e.prevDeg, e.prevSnapDeg = 0, e.loop = 0, e.startDist = Ne(d, [r, n]);
}
function jn(t, e, r) {
  var n = r.defaultDeg, a = r.prevDeg, i = a % 360, o = Math.floor(a / 360);
  i < 0 && (i += 360), i > t && i > 270 && t < 90 ? ++o : i < t && i < 90 && t > 270 && --o;
  var s = e * (o * 360 + t - n);
  return r.prevDeg = n + s, s;
}
function Ha(t, e, r, n) {
  return jn(Vt(n.startAbsoluteOrigin, [t, e]) / Math.PI * 180, r, n);
}
function Va(t, e, r, n, a, i) {
  var o = t.props.throttleRotate, s = o === void 0 ? 0 : o, l = r.prevSnapDeg, u = 0, d = !1;
  if (i) {
    var f = mv(t, e, n, a + n);
    d = f.isSnap, u = a + f.dist;
  }
  d || (u = Ct(a + n, s));
  var c = u - a;
  return r.prevSnapDeg = c, [c - l, c, u];
}
function Wl(t, e, r) {
  var n = O(e, 4), a = n[0], i = n[1], o = n[2], s = n[3];
  if (t === "none")
    return [];
  if (Xt(t))
    return t.map(function(m) {
      return Wl(m, [a, i, o, s], r)[0];
    });
  var l = O((t || "top").split("-"), 2), u = l[0], d = l[1], f = [a, i];
  u === "left" ? f = [o, a] : u === "right" ? f = [i, s] : u === "bottom" && (f = [s, o]);
  var c = [
    (f[0][0] + f[1][0]) / 2,
    (f[0][1] + f[1][1]) / 2
  ], v = tu(f, r);
  if (d) {
    var g = d === "top" || d === "left", h = u === "bottom" || u === "left";
    c = f[g && !h || !g && h ? 0 : 1];
  }
  return [[c, v]];
}
function vi(t, e) {
  if (e.isRequest)
    return e.requestAble === "rotatable";
  var r = e.inputEvent.target;
  if (Ut(r, pt("rotation-control")) || t.props.rotateAroundControls && Ut(r, pt("around-control")) || Ut(r, pt("control")) && Ut(r, pt("rotatable")))
    return !0;
  var n = t.props.rotationTarget;
  return n ? Zi(n, !0).some(function(a) {
    return a ? r === a || r.contains(a) : !1;
  }) : !1;
}
var nv = `.rotation {
position: absolute;
height: 40px;
width: 1px;
transform-origin: 50% 100%;
height: calc(40px * var(--zoom));
top: auto;
left: 0;
bottom: 100%;
will-change: transform;
}
.rotation .rotation-line {
display: block;
width: 100%;
height: 100%;
transform-origin: 50% 50%;
}
.rotation .rotation-control {
border-color: #4af;
border-color: var(--moveable-color);
background:#fff;
cursor: alias;
}
:global .view-rotation-dragging, .rotatable.direction.control {
cursor: alias;
}
.rotatable.direction.control.move {
cursor: move;
}
`, av = {
  name: "rotatable",
  canPinch: !0,
  props: [
    "rotatable",
    "rotationPosition",
    "throttleRotate",
    "renderDirections",
    "rotationTarget",
    "rotateAroundControls",
    "edge",
    "resolveAblesWithRotatable",
    "displayAroundControls"
  ],
  events: [
    "rotateStart",
    "beforeRotate",
    "rotate",
    "rotateEnd",
    "rotateGroupStart",
    "beforeRotateGroup",
    "rotateGroup",
    "rotateGroupEnd"
  ],
  css: [nv],
  viewClassName: function(t) {
    return t.isDragging("rotatable") ? pt("view-rotation-dragging") : "";
  },
  render: function(t, e) {
    var r = vr(t.props, "rotatable"), n = r.rotatable, a = r.rotationPosition, i = r.zoom, o = r.renderDirections, s = r.rotateAroundControls, l = r.resolveAblesWithRotatable, u = t.getState(), d = u.renderPoses, f = u.direction;
    if (!n)
      return null;
    var c = Wl(a, d, f), v = [];
    if (c.forEach(function(b, x) {
      var C = O(b, 2), w = C[0], M = C[1];
      v.push(e.createElement(
        "div",
        { key: "rotation".concat(x), className: pt("rotation"), style: {
          // tslint:disable-next-line: max-line-length
          transform: "translate(-50%) translate(".concat(w[0], "px, ").concat(w[1], "px) rotate(").concat(M, "rad)")
        } },
        e.createElement("div", { className: pt("line rotation-line"), style: {
          transform: "scaleX(".concat(i, ")")
        } }),
        e.createElement("div", { className: pt("control rotation-control"), style: {
          transform: "translate(0.5px) scale(".concat(i, ")")
        } })
      ));
    }), o) {
      var g = He(l || {}), h = {};
      g.forEach(function(b) {
        l[b].forEach(function(x) {
          h[x] = b;
        });
      });
      var m = [];
      Xt(o) && (m = o.map(function(b) {
        var x = h[b];
        return {
          data: x ? { resolve: x } : {},
          classNames: x ? ["move"] : [],
          dir: b
        };
      })), v.push.apply(v, K([], O(Ml(t, "rotatable", m, e)), !1));
    }
    return s && v.push.apply(v, K([], O(Il(t, e)), !1)), v;
  },
  dragControlCondition: vi,
  dragControlStart: function(t, e) {
    var r, n, a = e.datas, i = e.clientX, o = e.clientY, s = e.parentRotate, l = e.parentFlag, u = e.isPinch, d = e.isRequest, f = t.state, c = f.target, v = f.left, g = f.top, h = f.direction, m = f.beforeDirection, b = f.targetTransform, x = f.moveableClientRect, C = f.offsetMatrix, w = f.targetMatrix, M = f.allMatrix, S = f.width, E = f.height;
    if (!d && !c)
      return !1;
    var T = t.getRect();
    a.rect = T, a.transform = b, a.left = v, a.top = g;
    var R = function(nt) {
      var tt = Vl(t.state, nt);
      a.fixedDirection = tt.fixedDirection, a.fixedOffset = tt.fixedOffset, a.fixedPosition = tt.fixedPosition, F && F.setFixedPosition(nt);
    }, $ = function(nt) {
      var tt = rv(t.state, nt);
      a.fixedDirection = tt.fixedDirection, a.fixedOffset = tt.fixedOffset, a.fixedPosition = tt.fixedPosition, F && F.setFixedDirection(nt);
    }, _ = i, B = o;
    if (d || u || l) {
      var A = s || 0;
      a.beforeInfo = {
        origin: T.beforeOrigin,
        prevDeg: A,
        defaultDeg: A,
        prevSnapDeg: 0,
        startDist: 0
      }, a.afterInfo = I(I({}, a.beforeInfo), { origin: T.origin }), a.absoluteInfo = I(I({}, a.beforeInfo), { origin: T.origin, startValue: A });
    } else {
      var G = (n = e.inputEvent) === null || n === void 0 ? void 0 : n.target;
      if (G) {
        var N = G.getAttribute("data-direction") || "", W = df[N];
        if (W) {
          a.isControl = !0, a.isAroundControl = Ut(G, pt("around-control")), a.controlDirection = W;
          var X = G.getAttribute("data-resolve");
          X && (a.resolveAble = X);
          var V = Ov(f.rootMatrix, f.renderPoses, x);
          r = O(Kt(V, W), 2), _ = r[0], B = r[1];
        }
      }
      a.beforeInfo = { origin: T.beforeOrigin }, a.afterInfo = { origin: T.origin }, a.absoluteInfo = {
        origin: T.origin,
        startValue: T.rotation
      };
      var j = R;
      R = function(nt) {
        var tt = f.is3d ? 4 : 3, Z = O($t(ol(w, tt), nt), 2), vt = Z[0], xt = Z[1], Mt = ee(C, dr([vt, xt], tt)), Q = ee(M, dr([nt[0], nt[1]], tt));
        j(nt);
        var ut = f.posDelta;
        a.beforeInfo.origin = gt(Mt, ut), a.afterInfo.origin = gt(Q, ut), a.absoluteInfo.origin = gt(Q, ut), Fa(t, a.beforeInfo, _, B, x), Fa(t, a.afterInfo, _, B, x), Fa(t, a.absoluteInfo, _, B, x);
      }, $ = function(nt) {
        var tt = Kt([
          [0, 0],
          [S, 0],
          [0, E],
          [S, E]
        ], nt);
        R(tt);
      };
    }
    a.startClientX = _, a.startClientY = B, a.direction = h, a.beforeDirection = m, a.startValue = 0, a.datas = {}, ga(t, e, "rotate");
    var U = !1, F = !1;
    if (a.isControl && a.resolveAble) {
      var rt = a.resolveAble;
      rt === "resizable" && (F = fi.dragControlStart(t, I(I({}, new $r("resizable").dragStart([0, 0], e)), { parentPosition: a.controlPosition, parentFixedPosition: a.fixedPosition })));
    }
    F || (U = ne.dragStart(t, new $r().dragStart([0, 0], e))), R(Av(t));
    var et = Et(t, e, I(I({ set: function(nt) {
      a.startValue = nt * Math.PI / 180;
    }, setFixedDirection: $, setFixedPosition: R }, pa(t, e)), { dragStart: U, resizeStart: F })), J = it(t, "onRotateStart", et);
    return a.isRotate = J !== !1, f.snapRenderInfo = {
      request: e.isRequest
    }, a.isRotate ? et : !1;
  },
  dragControl: function(t, e) {
    var r, n, a, i = e.datas, o = e.clientDistX, s = e.clientDistY, l = e.parentRotate, u = e.parentFlag, d = e.isPinch, f = e.groupDelta, c = e.resolveMatrix, v = i.beforeDirection, g = i.beforeInfo, h = i.afterInfo, m = i.absoluteInfo, b = i.isRotate, x = i.startValue, C = i.rect, w = i.startClientX, M = i.startClientY;
    if (b) {
      fa(t, e, "rotate");
      var S = cf(e), E = v * S, T = t.props.parentMoveable, R = 0, $, _, B = 0, A, G, N = 0, W, X, V = 180 / Math.PI * x, j = m.startValue, U = !1, F = w + o, rt = M + s;
      if (!u && "parentDist" in e) {
        var et = e.parentDist;
        $ = et, A = et, W = et;
      } else d || u ? ($ = jn(l, v, g), A = jn(l, E, h), W = jn(l, E, m)) : ($ = Ha(F, rt, v, g), A = Ha(F, rt, E, h), W = Ha(F, rt, E, m), U = !0);
      if (_ = V + $, G = V + A, X = j + W, it(t, "onBeforeRotate", Et(t, e, {
        beforeRotation: _,
        rotation: G,
        absoluteRotation: X,
        setRotation: function(Tt) {
          A = Tt - V, $ = A, W = A;
        }
      }, !0)), r = O(Va(t, C, g, $, V, U), 3), R = r[0], $ = r[1], _ = r[2], n = O(Va(t, C, h, A, V, U), 3), B = n[0], A = n[1], G = n[2], a = O(Va(t, C, m, W, j, U), 3), N = a[0], W = a[1], X = a[2], !(!N && !B && !R && !T && !c)) {
        var J = va(i, "rotate(".concat(G, "deg)"), "rotate(".concat(A, "deg)"));
        c && (i.fixedPosition = Ni(t, i.targetAllTransform, i.fixedDirection, i.fixedOffset, i));
        var nt = wf(t, A, i), tt = gt($t(f || [0, 0], nt), i.prevInverseDist || [0, 0]);
        i.prevInverseDist = nt, i.requestValue = null;
        var Z = Dl(t, J, tt, d, e), vt = Z, xt = Ne([F, rt], m.startAbsoluteOrigin) - m.startDist, Mt = void 0;
        if (i.resolveAble === "resizable") {
          var Q = fi.dragControl(t, I(I({}, xn(e, t.state, [e.deltaX, e.deltaY], !!d, !1, "resizable")), { resolveMatrix: !0, parentDistance: xt }));
          Q && (Mt = Q, vt = au(vt, Q, e));
        }
        var ut = Et(t, e, I(I({ delta: B, dist: A, rotate: G, rotation: G, beforeDist: $, beforeDelta: R, beforeRotate: _, beforeRotation: _, absoluteDist: W, absoluteDelta: N, absoluteRotate: X, absoluteRotation: X, isPinch: !!d, resize: Mt }, Z), vt));
        return it(t, "onRotate", ut), ut;
      }
    }
  },
  dragControlEnd: function(t, e) {
    var r = e.datas;
    if (r.isRotate) {
      r.isRotate = !1;
      var n = ve(t, e, {});
      return it(t, "onRotateEnd", n), n;
    }
  },
  dragGroupControlCondition: vi,
  dragGroupControlStart: function(t, e) {
    var r = e.datas, n = t.state, a = n.left, i = n.top, o = n.beforeOrigin, s = this.dragControlStart(t, e);
    if (!s)
      return !1;
    s.set(r.beforeDirection * t.rotation);
    var l = Le(t, this, "dragControlStart", e, function(f, c) {
      var v = f.state, g = v.left, h = v.top, m = v.beforeOrigin, b = $t(gt([g, h], [a, i]), gt(m, o));
      return c.datas.startGroupClient = b, c.datas.groupClient = b, I(I({}, c), { parentRotate: 0 });
    }), u = I(I({}, s), { targets: t.props.targets, events: l }), d = it(t, "onRotateGroupStart", u);
    return r.isRotate = d !== !1, r.isRotate ? s : !1;
  },
  dragGroupControl: function(t, e) {
    var r = e.datas;
    if (r.isRotate) {
      xa(t, "onBeforeRotate", function(u) {
        it(t, "onBeforeRotateGroup", Et(t, e, I(I({}, u), { targets: t.props.targets }), !0));
      });
      var n = this.dragControl(t, e);
      if (n) {
        var a = r.beforeDirection, i = n.beforeDist, o = i / 180 * Math.PI, s = Le(t, this, "dragControl", e, function(u, d) {
          var f = d.datas.startGroupClient, c = O(d.datas.groupClient, 2), v = c[0], g = c[1], h = O(hn(f, o * a), 2), m = h[0], b = h[1], x = [m - v, b - g];
          return d.datas.groupClient = [m, b], I(I({}, d), { parentRotate: i, groupDelta: x });
        });
        t.rotation = a * n.beforeRotation;
        var l = I({ targets: t.props.targets, events: s, set: function(u) {
          t.rotation = u;
        }, setGroupRotation: function(u) {
          t.rotation = u;
        } }, n);
        return it(t, "onRotateGroup", l), l;
      }
    }
  },
  dragGroupControlEnd: function(t, e) {
    var r = e.isDrag, n = e.datas;
    if (n.isRotate) {
      this.dragControlEnd(t, e);
      var a = Le(t, this, "dragControlEnd", e), i = ve(t, e, {
        targets: t.props.targets,
        events: a
      });
      return it(t, "onRotateGroupEnd", i), r;
    }
  },
  /**
       * @method Moveable.Rotatable#request
       * @param {object} [e] - the Resizable's request parameter
       * @param {number} [e.deltaRotate=0] -  delta number of rotation
       * @param {number} [e.rotate=0] - absolute number of moveable's rotation
       * @return {Moveable.Requester} Moveable Requester
       * @example
  
       * // Instantly Request (requestStart - request - requestEnd)
       * moveable.request("rotatable", { deltaRotate: 10 }, true);
       *
       * * moveable.request("rotatable", { rotate: 10 }, true);
       *
       * // requestStart
       * const requester = moveable.request("rotatable");
       *
       * // request
       * requester.request({ deltaRotate: 10 });
       * requester.request({ deltaRotate: 10 });
       * requester.request({ deltaRotate: 10 });
       *
       * requester.request({ rotate: 10 });
       * requester.request({ rotate: 20 });
       * requester.request({ rotate: 30 });
       *
       * // requestEnd
       * requester.requestEnd();
       */
  request: function(t) {
    var e = {}, r = 0, n = t.getRotation();
    return {
      isControl: !0,
      requestStart: function() {
        return { datas: e };
      },
      request: function(a) {
        return "deltaRotate" in a ? r += a.deltaRotate : "rotate" in a && (r = a.rotate - n), { datas: e, parentDist: r };
      },
      requestEnd: function() {
        return { datas: e, isDrag: !0 };
      }
    };
  }
};
function iv(t, e) {
  var r, n = t.direction, a = t.classNames, i = t.size, o = t.pos, s = t.zoom, l = t.key, u = n === "horizontal", d = u ? "Y" : "X";
  return e.createElement("div", {
    key: l,
    className: a.join(" "),
    style: (r = {}, r[u ? "width" : "height"] = "".concat(i), r.transform = "translate(".concat(o[0], ", ").concat(o[1], ") translate").concat(d, "(-50%) scale").concat(d, "(").concat(s, ")"), r)
  });
}
function Yi(t, e) {
  return iv(I(I({}, t), { classNames: K([
    pt("line", "guideline", t.direction)
  ], O(t.classNames), !1).filter(function(r) {
    return r;
  }), size: t.size || "".concat(t.sizeValue, "px"), pos: t.pos || t.posValue.map(function(r) {
    return "".concat(Ct(r, 0.1), "px");
  }) }), e);
}
function jo(t, e, r, n, a, i, o, s) {
  var l = t.props.zoom;
  return r.map(function(u, d) {
    var f = u.type, c = u.pos, v = [0, 0];
    return v[o] = n, v[o ? 0 : 1] = -a + c, Yi({
      key: "".concat(e, "TargetGuideline").concat(d),
      classNames: [pt("target", "bold", f)],
      posValue: v,
      sizeValue: i,
      zoom: l,
      direction: e
    }, s);
  });
}
function qo(t, e, r, n, a, i) {
  var o = t.props, s = o.zoom, l = o.isDisplayInnerSnapDigit, u = e === "horizontal" ? Ze : Je, d = a[u.start], f = a[u.end];
  return r.filter(function(c) {
    var v = c.hide, g = c.elementRect;
    if (v)
      return !1;
    if (l && g) {
      var h = g.rect;
      if (h[u.start] <= d && f <= h[u.end])
        return !1;
    }
    return !0;
  }).map(function(c, v) {
    var g = c.pos, h = c.size, m = c.element, b = c.className, x = [
      -n[0] + g[0],
      -n[1] + g[1]
    ];
    return Yi({
      key: "".concat(e, "-default-guideline-").concat(v),
      classNames: m ? [pt("bold"), b] : [pt("normal"), b],
      direction: e,
      posValue: x,
      sizeValue: h,
      zoom: s
    }, i);
  });
}
function Kr(t, e, r, n, a, i, o, s) {
  var l, u = t.props, d = u.snapDigit, f = d === void 0 ? 0 : d, c = u.isDisplaySnapDigit, v = c === void 0 ? !0 : c, g = u.snapDistFormat, h = g === void 0 ? function(M, S) {
    return M;
  } : g, m = u.zoom, b = e === "horizontal" ? "X" : "Y", x = e === "vertical" ? "height" : "width", C = Math.abs(a), w = v ? parseFloat(C.toFixed(f)) : 0;
  return s.createElement(
    "div",
    { key: "".concat(e, "-").concat(r, "-guideline-").concat(n), className: pt("guideline-group", e), style: (l = {
      left: "".concat(i[0], "px"),
      top: "".concat(i[1], "px")
    }, l[x] = "".concat(C, "px"), l) },
    Yi({
      direction: e,
      classNames: [pt(r), o],
      size: "100%",
      posValue: [0, 0],
      sizeValue: C,
      zoom: m
    }, s),
    s.createElement("div", { className: pt("size-value", "gap"), style: {
      transform: "translate".concat(b, "(-50%) scale(").concat(m, ")")
    } }, w > 0 ? h(w, e) : "")
  );
}
function ov(t, e, r, n) {
  var a = t === "vertical" ? 0 : 1, i = t === "vertical" ? 1 : 0, o = a ? Ze : Je, s = r[o.start], l = r[o.end];
  return iu(e, function(u) {
    return u.pos[a];
  }).map(function(u) {
    var d = [], f = [], c = [];
    return u.forEach(function(v) {
      var g, h, m = v.element, b = v.elementRect.rect;
      if (b[o.end] < s)
        d.push(v);
      else if (l < b[o.start])
        f.push(v);
      else if (b[o.start] <= s && l <= b[o.end] && n) {
        var x = v.pos, C = { element: m, rect: I(I({}, b), (g = {}, g[o.end] = b[o.start], g)) }, w = { element: m, rect: I(I({}, b), (h = {}, h[o.start] = b[o.end], h)) }, M = [0, 0], S = [0, 0];
        M[a] = x[a], M[i] = x[i], S[a] = x[a], S[i] = x[i] + v.size, d.push({
          type: t,
          pos: M,
          size: 0,
          elementRect: C,
          direction: "",
          elementDirection: "end"
        }), f.push({
          type: t,
          pos: S,
          size: 0,
          elementRect: w,
          direction: "",
          elementDirection: "start"
        });
      }
    }), d.sort(function(v, g) {
      return g.pos[i] - v.pos[i];
    }), f.sort(function(v, g) {
      return v.pos[i] - g.pos[i];
    }), {
      total: u,
      start: d,
      end: f,
      inner: c
    };
  });
}
function sv(t, e, r, n, a) {
  var i = t.props.isDisplayInnerSnapDigit, o = [];
  return ["vertical", "horizontal"].forEach(function(s) {
    var l = e.filter(function(m) {
      return m.type === s;
    }), u = s === "vertical" ? 1 : 0, d = u ? 0 : 1, f = ov(s, l, n, i), c = u ? Je : Ze, v = u ? Ze : Je, g = n[c.start], h = n[c.end];
    f.forEach(function(m) {
      var b = m.total, x = m.start, C = m.end, w = m.inner, M = r[d] + b[0].pos[d] - n[v.start], S = n;
      x.forEach(function(E) {
        var T = E.elementRect.rect, R = S[c.start] - T[c.end];
        if (R > 0) {
          var $ = [0, 0];
          $[u] = r[u] + S[c.start] - g - R, $[d] = M, o.push(Kr(t, s, "dashed", o.length, R, $, E.className, a));
        }
        S = T;
      }), S = n, C.forEach(function(E) {
        var T = E.elementRect.rect, R = T[c.start] - S[c.end];
        if (R > 0) {
          var $ = [0, 0];
          $[u] = r[u] + S[c.end] - g, $[d] = M, o.push(Kr(t, s, "dashed", o.length, R, $, E.className, a));
        }
        S = T;
      }), w.forEach(function(E) {
        var T = E.elementRect.rect, R = g - T[c.start], $ = T[c.end] - h, _ = [0, 0], B = [0, 0];
        _[u] = r[u] - R, _[d] = M, B[u] = r[u] + h - g, B[d] = M, o.push(Kr(t, s, "dashed", o.length, R, _, E.className, a)), o.push(Kr(t, s, "dashed", o.length, $, B, E.className, a));
      });
    });
  }), o;
}
function lv(t, e, r, n, a) {
  var i = [];
  return ["horizontal", "vertical"].forEach(function(o) {
    var s = e.filter(function(m) {
      return m.type === o;
    }).slice(0, 1), l = o === "vertical" ? 0 : 1, u = l ? 0 : 1, d = l ? Je : Ze, f = l ? Ze : Je, c = n[d.start], v = n[d.end], g = n[f.start], h = n[f.end];
    s.forEach(function(m) {
      var b = m.gap, x = m.gapRects, C = Math.max.apply(Math, K([g], O(x.map(function(S) {
        var E = S.rect;
        return E[f.start];
      })), !1)), w = Math.min.apply(Math, K([h], O(x.map(function(S) {
        var E = S.rect;
        return E[f.end];
      })), !1)), M = (C + w) / 2;
      C === w || M === (g + h) / 2 || x.forEach(function(S) {
        var E = S.rect, T = S.className, R = [r[0], r[1]];
        if (E[d.end] < c)
          R[l] += E[d.end] - c;
        else if (v < E[d.start])
          R[l] += E[d.start] - c - b;
        else
          return;
        R[u] += M - g, i.push(Kr(t, l ? "vertical" : "horizontal", "gap", i.length, b, R, T, a));
      });
    });
  }), i;
}
function pi(t) {
  var e, r, n = t.state, a = n.containerClientRect, i = n.hasFixed, o = a.overflow, s = a.scrollHeight, l = a.scrollWidth, u = a.clientHeight, d = a.clientWidth, f = a.clientLeft, c = a.clientTop, v = t.props, g = v.snapGap, h = g === void 0 ? !0 : g, m = v.verticalGuidelines, b = v.horizontalGuidelines, x = v.snapThreshold, C = x === void 0 ? 5 : x, w = v.maxSnapElementGuidelineDistance, M = w === void 0 ? 1 / 0 : w, S = v.isDisplayGridGuidelines, E = me(be(t.state)), T = E.top, R = E.left, $ = E.bottom, _ = E.right, B = { top: T, left: R, bottom: $, right: _, center: (R + _) / 2, middle: (T + $) / 2 }, A = fv(t), G = K([], O(A), !1), N = ((r = (e = n.snapThresholdInfo) === null || e === void 0 ? void 0 : e.multiples) !== null && r !== void 0 ? r : [1, 1]).map(function(j) {
    return j * C;
  });
  h && G.push.apply(G, K([], O(uv(t, B, N)), !1));
  var W = I({}, n.snapOffset || {
    left: 0,
    top: 0,
    bottom: 0,
    right: 0
  });
  if (G.push.apply(G, K([], O(cv(t, o ? l : d, o ? s : u, f, c, W, S)), !1)), i) {
    var X = a.left, V = a.top;
    W.left += X, W.top += V, W.right += X, W.bottom += V;
  }
  return G.push.apply(G, K([], O(Xl(b || !1, m || !1, o ? l : d, o ? s : u, f, c, W)), !1)), G = G.filter(function(j) {
    var U = j.element, F = j.elementRect, rt = j.type;
    if (!U || !F)
      return !0;
    var et = F.rect;
    return Yl(B, et, rt, M);
  }), G;
}
function uv(t, e, r) {
  var n = t.props, a = n.maxSnapElementGuidelineDistance, i = a === void 0 ? 1 / 0 : a, o = n.maxSnapElementGapDistance, s = o === void 0 ? 1 / 0 : o, l = t.state.elementRects, u = [];
  return [
    ["vertical", Ze, Je],
    ["horizontal", Je, Ze]
  ].forEach(function(d) {
    var f = O(d, 3), c = f[0], v = f[1], g = f[2], h = e[v.start], m = e[v.end], b = e[v.center], x = e[g.start], C = e[g.end], w = {
      left: r[0],
      top: r[1]
    };
    function M(T) {
      var R = T.rect, $ = w[v.start];
      return R[v.end] < h + $ ? h - R[v.end] : m - $ < R[v.start] ? R[v.start] - m : -1;
    }
    var S = l.filter(function(T) {
      var R = T.rect;
      return R[g.start] > C || R[g.end] < x ? !1 : M(T) > 0;
    }).sort(function(T, R) {
      return M(T) - M(R);
    }), E = [];
    S.forEach(function(T) {
      S.forEach(function(R) {
        if (T !== R) {
          var $ = T.rect, _ = R.rect, B = $[g.start], A = $[g.end], G = _[g.start], N = _[g.end];
          B > N || G > A || E.push([T, R]);
        }
      });
    }), E.forEach(function(T) {
      var R = O(T, 2), $ = R[0], _ = R[1], B = $.rect, A = _.rect, G = B[v.start], N = B[v.end], W = A[v.start], X = A[v.end], V = w[v.start], j = 0, U = 0, F = !1, rt = !1, et = !1;
      if (N <= h && m <= W) {
        if (rt = !0, j = (W - N - (m - h)) / 2, U = N + j + (m - h) / 2, Y(U - b) > V)
          return;
      } else if (N < W && X < h + V) {
        if (F = !0, j = W - N, U = X + j, Y(U - h) > V)
          return;
      } else if (N < W && m - V < G) {
        if (et = !0, j = W - N, U = G - j, Y(U - m) > V)
          return;
      } else
        return;
      j && Yl(e, A, c, i) && (j > s || u.push({
        type: c,
        pos: c === "vertical" ? [U, 0] : [0, U],
        element: _.element,
        size: 0,
        className: _.className,
        isStart: F,
        isCenter: rt,
        isEnd: et,
        gap: j,
        hide: !0,
        gapRects: [$, _],
        direction: "",
        elementDirection: ""
      }));
    });
  }), u;
}
function dv(t, e, r, n) {
  var a, i, o = t.props, s = t.state, l = o.snapGridAll, u = o.snapGridWidth, d = u === void 0 ? 0 : u, f = o.snapGridHeight, c = f === void 0 ? 0 : f, v = s.snapRenderInfo, g = v && (((a = v.direction) === null || a === void 0 ? void 0 : a[0]) || ((i = v.direction) === null || i === void 0 ? void 0 : i[1])), h = t.moveables;
  if (l && h && g && (d || c)) {
    if (s.snapThresholdInfo)
      return;
    s.snapThresholdInfo = {
      multiples: [1, 1],
      offset: [0, 0]
    };
    var m = t.getRect(), b = m.children, x = v.direction;
    if (b) {
      var C = x.map(function(M, S) {
        var E = S === 0 ? {
          snapSize: d,
          posName: "left",
          sizeName: "width",
          clientOffset: n.left - e
        } : {
          snapSize: c,
          posName: "top",
          sizeName: "height",
          clientOffset: n.top - r
        }, T = E.snapSize, R = E.posName, $ = E.sizeName, _ = E.clientOffset;
        if (!T)
          return {
            dir: M,
            multiple: 1,
            snapSize: T,
            snapOffset: 0
          };
        var B = m[$], A = m[R], G = _s(b.map(function(F) {
          return [
            F[R] - A,
            F[$],
            B - F[$] - F[R] + A
          ];
        })).filter(function(F) {
          return F;
        }).sort(function(F, rt) {
          return F - rt;
        }), N = G[0], W = G.map(function(F) {
          return Ct(F / N, 0.1) * T;
        }), X = 1, V = Ct(B / N, 0.1);
        for (X = 1; X <= 10 && !W.every(function(F) {
          return F * X % 1 === 0;
        }); ++X)
          ;
        var j = (-M + 1) / 2, U = Un(A - _, A - _ + B, j, 1 - j);
        return {
          multiple: V * X,
          dir: M,
          snapSize: T,
          snapOffset: Math.round(U / T)
        };
      }), w = C.map(function(M) {
        return M.multiple || 1;
      });
      s.snapThresholdInfo.multiples = w, s.snapThresholdInfo.offset = C.map(function(M) {
        return M.snapOffset;
      }), C.forEach(function(M, S) {
        M.snapSize;
      });
    }
  } else
    s.snapThresholdInfo = null;
}
function cv(t, e, r, n, a, i, o) {
  n === void 0 && (n = 0), a === void 0 && (a = 0);
  var s = t.props, l = t.state, u = s.snapGridWidth, d = u === void 0 ? 0 : u, f = s.snapGridHeight, c = f === void 0 ? 0 : f, v = [], g = i.left, h = i.top, m = [0, 0];
  dv(t, n, a, i);
  var b = l.snapThresholdInfo, x = d, C = c;
  if (b && (d *= b.multiples[0] || 1, c *= b.multiples[1] || 1, m = b.offset), c) {
    for (var w = function(S) {
      v.push({
        type: "horizontal",
        pos: [
          g,
          Ct(m[1] * C + S - a + h, 0.1)
        ],
        className: pt("grid-guideline"),
        size: e,
        hide: !o,
        direction: "",
        grid: !0
      });
    }, M = 0; M <= r * 2; M += c)
      w(M);
    for (var M = -c; M >= -r; M -= c)
      w(M);
  }
  if (d) {
    for (var w = function(E) {
      v.push({
        type: "vertical",
        pos: [
          Ct(m[0] * x + E - n + g, 0.1),
          h
        ],
        className: pt("grid-guideline"),
        size: r,
        hide: !o,
        direction: "",
        grid: !0
      });
    }, M = 0; M <= e * 2; M += d)
      w(M);
    for (var M = -d; M >= -e; M -= d)
      w(M);
  }
  return v;
}
function Yl(t, e, r, n) {
  return r === "horizontal" ? Y(t.right - e.left) <= n || Y(t.left - e.right) <= n || t.left <= e.right && e.left <= t.right : r === "vertical" ? Y(t.bottom - e.top) <= n || Y(t.top - e.bottom) <= n || t.top <= e.bottom && e.top <= t.bottom : !0;
}
function fv(t) {
  var e = t.state, r = t.props.elementGuidelines, n = r === void 0 ? [] : r;
  if (!n.length)
    return e.elementRects = [], [];
  var a = (e.elementRects || []).filter(function(c) {
    return !c.refresh;
  }), i = n.map(function(c) {
    return Pe(c) && "element" in c ? I(I({}, c), { element: Ie(c.element, !0) }) : {
      element: Ie(c, !0)
    };
  }).filter(function(c) {
    return c.element;
  }), o = Sc(a.map(function(c) {
    return c.element;
  }), i.map(function(c) {
    return c.element;
  })), s = o.maintained, l = o.added, u = [];
  s.forEach(function(c) {
    var v = O(c, 2), g = v[0], h = v[1];
    u[h] = a[g];
  }), vv(t, l.map(function(c) {
    return i[c];
  })).map(function(c, v) {
    u[l[v]] = c;
  }), e.elementRects = u;
  var d = Fi(t.props.elementSnapDirections), f = [];
  return u.forEach(function(c) {
    var v = c.element, g = c.top, h = g === void 0 ? d.top : g, m = c.left, b = m === void 0 ? d.left : m, x = c.right, C = x === void 0 ? d.right : x, w = c.bottom, M = w === void 0 ? d.bottom : w, S = c.center, E = S === void 0 ? d.center : S, T = c.middle, R = T === void 0 ? d.middle : T, $ = c.className, _ = c.rect, B = Hi({
      top: h,
      right: C,
      left: b,
      bottom: M,
      center: E,
      middle: R
    }, _), A = B.horizontal, G = B.vertical, N = B.horizontalNames, W = B.verticalNames, X = _.top, V = _.left, j = _.right - V, U = _.bottom - X, F = [j, U];
    G.forEach(function(rt, et) {
      f.push({
        type: "vertical",
        element: v,
        pos: [
          Ct(rt, 0.1),
          X
        ],
        size: U,
        sizes: F,
        className: $,
        elementRect: c,
        elementDirection: No[W[et]] || W[et],
        direction: ""
      });
    }), A.forEach(function(rt, et) {
      f.push({
        type: "horizontal",
        element: v,
        pos: [
          V,
          Ct(rt, 0.1)
        ],
        size: j,
        sizes: F,
        className: $,
        elementRect: c,
        elementDirection: No[N[et]] || N[et],
        direction: ""
      });
    });
  }), f;
}
function Uo(t, e) {
  return t ? t.map(function(r) {
    var n = Pe(r) ? r : { pos: r }, a = n.pos;
    return kr(a) ? n : I(I({}, n), { pos: Ot(a, e) });
  }) : [];
}
function Xl(t, e, r, n, a, i, o) {
  a === void 0 && (a = 0), i === void 0 && (i = 0), o === void 0 && (o = { left: 0, top: 0, right: 0, bottom: 0 });
  var s = [], l = o.left, u = o.top, d = o.bottom, f = o.right, c = r + f - l, v = n + d - u;
  return Uo(t, v).forEach(function(g) {
    s.push({
      type: "horizontal",
      pos: [
        l,
        Ct(g.pos - i + u, 0.1)
      ],
      size: c,
      className: g.className,
      direction: ""
    });
  }), Uo(e, c).forEach(function(g) {
    s.push({
      type: "vertical",
      pos: [
        Ct(g.pos - a + l, 0.1),
        u
      ],
      size: v,
      className: g.className,
      direction: ""
    });
  }), s;
}
function vv(t, e) {
  if (!e.length)
    return [];
  var r = t.props.groupable, n = t.state, a = n.containerClientRect, i = n.rootMatrix, o = n.is3d, s = n.offsetDelta, l = o ? 4 : 3, u = O(zf(i, a, l), 2), d = u[0], f = u[1], c = r ? 0 : s[0], v = r ? 0 : s[1];
  return e.map(function(g) {
    var h = g.element.getBoundingClientRect(), m = h.left - d - c, b = h.top - f - v, x = b + h.height, C = m + h.width, w = O(Ar(i, [m, b], l), 2), M = w[0], S = w[1], E = O(Ar(i, [C, x], l), 2), T = E[0], R = E[1];
    return I(I({}, g), { rect: {
      left: M,
      right: T,
      top: S,
      bottom: R,
      center: (M + T) / 2,
      middle: (S + R) / 2
    } });
  });
}
function zn(t) {
  var e = t.state, r = e.container, n = t.props.snapContainer || r;
  if (e.snapContainer === n && e.guidelines && e.guidelines.length)
    return !1;
  var a = e.containerClientRect, i = {
    left: 0,
    top: 0,
    bottom: 0,
    right: 0
  };
  if (r !== n) {
    var o = Ie(n, !0);
    if (o) {
      var s = nn(o), l = es(e, [
        s.left - a.left,
        s.top - a.top
      ]), u = es(e, [
        s.right - a.right,
        s.bottom - a.bottom
      ]);
      i.left = Ct(l[0], 1e-5), i.top = Ct(l[1], 1e-5), i.right = Ct(u[0], 1e-5), i.bottom = Ct(u[1], 1e-5);
    }
  }
  return e.snapContainer = n, e.snapOffset = i, e.guidelines = pi(t), e.enableSnap = !0, !0;
}
function jl(t, e, r, n, a, i) {
  var o = gr(t, e, r, i ? 4 : 3), s = Kt(o, n);
  return ji(o, gt(a, s));
}
function Ko(t) {
  return t ? t / Y(t) : 0;
}
function pv(t, e, r, n, a, i) {
  var o = i.fixedDirection, s = Ff(r, o, n), l = Wi(t, e, r, n), u = K(K([], O(Qf(t, e, s, n, a, i)), !1), O(Fl(t, l, i)), !1), d = ea(u, 0), f = ea(u, 1);
  return {
    width: {
      isBound: d.isBound,
      offset: d.offset[0]
    },
    height: {
      isBound: f.isBound,
      offset: f.offset[1]
    }
  };
}
function gv(t, e, r, n, a, i, o, s, l) {
  var u = Kt(e, o), d = ya(t, s, {
    vertical: [u[0]],
    horizontal: [u[1]]
  }), f = d.horizontal.offset, c = d.vertical.offset;
  if (Ct(c, si) || Ct(f, si)) {
    var v = O(Ae({
      datas: l,
      distX: -c,
      distY: -f
    }), 2), g = v[0], h = v[1], m = Math.min(a || 1 / 0, r + o[0] * g), b = Math.min(i || 1 / 0, n + o[1] * h);
    return [m - r, b - n];
  }
  return [0, 0];
}
function ql(t, e, r, n, a, i, o, s) {
  for (var l = be(t.state), u = t.props.keepRatio, d = 0, f = 0, c = 0; c < 2; ++c) {
    var v = e(d, f), g = pv(t, v, a, u, o, s), h = g.width, m = g.height, b = h.isBound, x = m.isBound, C = h.offset, w = m.offset;
    if (c === 1 && (b || (C = 0), x || (w = 0)), c === 0 && o && !b && !x)
      return [0, 0];
    if (u) {
      var M = Y(C) * (r ? 1 / r : 1), S = Y(w) * (n ? 1 / n : 1), E = b && x ? M < S : x || !b && M < S;
      E ? C = r * w / n : w = n * C / r;
    }
    d += C, f += w;
  }
  if (!u && a[0] && a[1]) {
    var T = ev(t, l, a, i, s), R = T.maxWidth, $ = T.maxHeight, _ = O(gv(t, e(d, f).map(function(G) {
      return G.map(function(N) {
        return Ct(N, si);
      });
    }), r + d, n + f, R, $, a, o, s), 2), C = _[0], w = _[1];
    d += C, f += w;
  }
  return [d, f];
}
function en(t) {
  return t < 0 && (t = t % 360 + 360), t %= 360, t;
}
function hv(t, e) {
  e = en(e);
  var r = Math.floor(t / 360), n = r * 360 + 360 - e, a = r * 360 + e;
  return Y(t - n) < Y(t - a) ? n : a;
}
function Wa(t, e) {
  t = en(t), e = en(e);
  var r = en(t - e);
  return Math.min(r, 360 - r);
}
function mv(t, e, r, n) {
  var a, i = t.props, o = (a = i[Ol]) !== null && a !== void 0 ? a : 5, s = i[Al];
  if (Lr(t, "rotatable")) {
    var l = e.pos1, u = e.pos2, d = e.pos3, f = e.pos4, c = e.origin, v = r * Math.PI / 180, g = [l, u, d, f].map(function(w) {
      return gt(w, c);
    }), h = g.map(function(w) {
      return hn(w, v);
    }), m = K(K([], O(Of(t, g, h, c, r)), !1), O(jf(t, g, h, c, r)), !1);
    m.sort(function(w, M) {
      return Y(w - r) - Y(M - r);
    });
    var b = m.length > 0;
    if (b)
      return {
        isSnap: b,
        dist: b ? m[0] : r
      };
  }
  if (s?.length && o) {
    var x = s.slice().sort(function(w, M) {
      return Wa(w, n) - Wa(M, n);
    }), C = x[0];
    if (Wa(C, n) <= o)
      return {
        isSnap: !0,
        dist: r + hv(n, C) - n
      };
  }
  return {
    isSnap: !1,
    dist: r
  };
}
function yv(t, e, r, n, a, i, o) {
  if (!Lr(t, "resizable"))
    return [0, 0];
  var s = o.fixedDirection, l = o.nextAllMatrix, u = t.state, d = u.allMatrix, f = u.is3d;
  return ql(t, function(c, v) {
    return jl(l || d, e + c, r + v, s, a, f);
  }, e, r, n, a, i, o);
}
function bv(t, e, r, n, a) {
  if (!Lr(t, "scalable"))
    return [0, 0];
  var i = a.startOffsetWidth, o = a.startOffsetHeight, s = a.fixedPosition, l = a.fixedDirection, u = a.is3d, d = ql(t, function(f, c) {
    return jl(yf(a, $t(e, [f / i, c / o])), i, o, l, s, u);
  }, i, o, r, s, n, a);
  return [d[0] / i, d[1] / o];
}
function xv(t, e) {
  e.absolutePoses = be(t.state);
}
function Zo(t) {
  var e = [];
  return t.forEach(function(r) {
    r.guidelineInfos.forEach(function(n) {
      var a = n.guideline;
      de(e, function(i) {
        return i.guideline === a;
      }) || (a.direction = "", e.push({ guideline: a, posInfo: r }));
    });
  }), e.map(function(r) {
    var n = r.guideline, a = r.posInfo;
    return I(I({}, n), { direction: a.direction });
  });
}
function Jo(t, e, r, n, a, i) {
  var o = Li(ha(t, i), e, r), s = o.vertical, l = o.horizontal, u = Sr();
  s.forEach(function(g) {
    g.isBound && (g.direction === "start" && (u.left = !0), g.direction === "end" && (u.right = !0), n.push({
      type: "bounds",
      pos: g.pos
    }));
  }), l.forEach(function(g) {
    g.isBound && (g.direction === "start" && (u.top = !0), g.direction === "end" && (u.bottom = !0), a.push({
      type: "bounds",
      pos: g.pos
    }));
  });
  var d = qf(t), f = d.boundMap, c = d.vertical, v = d.horizontal;
  return c.forEach(function(g) {
    Fe(n, function(h) {
      var m = h.type, b = h.pos;
      return m === "bounds" && b === g;
    }) >= 0 || n.push({
      type: "bounds",
      pos: g
    });
  }), v.forEach(function(g) {
    Fe(a, function(h) {
      var m = h.type, b = h.pos;
      return m === "bounds" && b === g;
    }) >= 0 || a.push({
      type: "bounds",
      pos: g
    });
  }), {
    boundMap: u,
    innerBoundMap: f
  };
}
var Cv = Ki("", ["resizable", "scalable"]), wv = {
  name: "snappable",
  dragRelation: "strong",
  props: [
    "snappable",
    "snapContainer",
    "snapDirections",
    "elementSnapDirections",
    "snapGap",
    "snapGridWidth",
    "snapGridHeight",
    "isDisplaySnapDigit",
    "isDisplayInnerSnapDigit",
    "isDisplayGridGuidelines",
    "snapDigit",
    "snapThreshold",
    "snapRenderThreshold",
    "snapGridAll",
    Ol,
    Al,
    _l,
    Bl,
    "horizontalGuidelines",
    "verticalGuidelines",
    "elementGuidelines",
    "bounds",
    "innerBounds",
    "snapDistFormat",
    "maxSnapElementGuidelineDistance",
    "maxSnapElementGapDistance"
  ],
  events: ["snap", "bound"],
  css: [
    `:host {
--bounds-color: #d66;
}
.guideline {
pointer-events: none;
z-index: 2;
}
.guideline.bounds {
background: #d66;
background: var(--bounds-color);
}
.guideline-group {
position: absolute;
top: 0;
left: 0;
}
.guideline-group .size-value {
position: absolute;
color: #f55;
font-size: 12px;
font-size: calc(12px * var(--zoom));
font-weight: bold;
}
.guideline-group.horizontal .size-value {
transform-origin: 50% 100%;
transform: translateX(-50%);
left: 50%;
bottom: 5px;
bottom: calc(2px + 3px * var(--zoom));
}
.guideline-group.vertical .size-value {
transform-origin: 0% 50%;
top: 50%;
transform: translateY(-50%);
left: 5px;
left: calc(2px + 3px * var(--zoom));
}
.guideline.gap {
background: #f55;
}
.size-value.gap {
color: #f55;
}
`
  ],
  render: function(t, e) {
    var r = t.state, n = r.top, a = r.left, i = r.pos1, o = r.pos2, s = r.pos3, l = r.pos4, u = r.snapRenderInfo, d = t.props.snapRenderThreshold, f = d === void 0 ? 1 : d;
    if (!u || !u.render || !Lr(t, ""))
      return Er(t, "boundMap", Sr(), function(J) {
        return JSON.stringify(J);
      }), Er(t, "innerBoundMap", Sr(), function(J) {
        return JSON.stringify(J);
      }), [];
    r.guidelines = pi(t);
    var c = Math.min(i[0], o[0], s[0], l[0]), v = Math.min(i[1], o[1], s[1], l[1]), g = u.externalPoses || [], h = be(t.state), m = [], b = [], x = [], C = [], w = [], M = me(h), S = M.width, E = M.height, T = M.top, R = M.left, $ = M.bottom, _ = M.right, B = { left: R, right: _, top: T, bottom: $, center: (R + _) / 2, middle: (T + $) / 2 }, A = g.length > 0, G = A ? me(g) : {};
    if (!u.request) {
      if (u.direction && w.push(Lf(t, h, u.direction, f, f)), u.snap) {
        var N = me(h);
        u.center && (N.middle = (N.top + N.bottom) / 2, N.center = (N.left + N.right) / 2), w.push(Lo(t, N, f, f));
      }
      A && (u.center && (G.middle = (G.top + G.bottom) / 2, G.center = (G.left + G.right) / 2), w.push(Lo(t, G, f, f))), w.forEach(function(J) {
        var nt = J.vertical.posInfos, tt = J.horizontal.posInfos;
        m.push.apply(m, K([], O(nt.filter(function(Z) {
          var vt = Z.guidelineInfos;
          return vt.some(function(xt) {
            var Mt = xt.guideline;
            return !Mt.hide;
          });
        }).map(function(Z) {
          return {
            type: "snap",
            pos: Z.pos
          };
        })), !1)), b.push.apply(b, K([], O(tt.filter(function(Z) {
          var vt = Z.guidelineInfos;
          return vt.some(function(xt) {
            var Mt = xt.guideline;
            return !Mt.hide;
          });
        }).map(function(Z) {
          return {
            type: "snap",
            pos: Z.pos
          };
        })), !1)), x.push.apply(x, K([], O(Zo(nt)), !1)), C.push.apply(C, K([], O(Zo(tt)), !1));
      });
    }
    var W = Jo(t, [R, _], [T, $], m, b), X = W.boundMap, V = W.innerBoundMap;
    A && Jo(t, [G.left, G.right], [G.top, G.bottom], m, b, u.externalBounds);
    var j = K(K([], O(x), !1), O(C), !1), U = j.filter(function(J) {
      return J.element && !J.gapRects;
    }), F = j.filter(function(J) {
      return J.gapRects;
    }).sort(function(J, nt) {
      return J.gap - nt.gap;
    });
    it(t, "onSnap", {
      guidelines: j.filter(function(J) {
        var nt = J.element;
        return !nt;
      }),
      elements: U,
      gaps: F
    }, !0);
    var rt = Er(t, "boundMap", X, function(J) {
      return JSON.stringify(J);
    }, Sr()), et = Er(t, "innerBoundMap", V, function(J) {
      return JSON.stringify(J);
    }, Sr());
    return (X === rt || V === et) && it(t, "onBound", {
      bounds: X,
      innerBounds: V
    }, !0), K(K(K(K(K(K([], O(sv(t, U, [c, v], B, e)), !1), O(lv(t, F, [c, v], B, e)), !1), O(qo(t, "horizontal", C, [a, n], B, e)), !1), O(qo(t, "vertical", x, [a, n], B, e)), !1), O(jo(t, "horizontal", b, c, n, S, 0, e)), !1), O(jo(t, "vertical", m, v, a, E, 1, e)), !1);
  },
  dragStart: function(t, e) {
    t.state.snapRenderInfo = {
      request: e.isRequest,
      snap: !0,
      center: !0
    }, zn(t);
  },
  drag: function(t) {
    var e = t.state;
    zn(t) || (e.guidelines = pi(t)), e.snapRenderInfo && (e.snapRenderInfo.render = !0);
  },
  pinchStart: function(t) {
    this.unset(t);
  },
  dragEnd: function(t) {
    this.unset(t);
  },
  dragControlCondition: function(t, e) {
    if (Cv(t, e) || vi(t, e))
      return !0;
    if (!e.isRequest && e.inputEvent)
      return Ut(e.inputEvent.target, pt("snap-control"));
  },
  dragControlStart: function(t) {
    t.state.snapRenderInfo = null, zn(t);
  },
  dragControl: function(t) {
    this.drag(t);
  },
  dragControlEnd: function(t) {
    this.unset(t);
  },
  dragGroupStart: function(t, e) {
    this.dragStart(t, e);
  },
  dragGroup: function(t) {
    this.drag(t);
  },
  dragGroupEnd: function(t) {
    this.unset(t);
  },
  dragGroupControlStart: function(t) {
    t.state.snapRenderInfo = null, zn(t);
  },
  dragGroupControl: function(t) {
    this.drag(t);
  },
  dragGroupControlEnd: function(t) {
    this.unset(t);
  },
  unset: function(t) {
    var e = t.state;
    e.enableSnap = !1, e.guidelines = [], e.snapRenderInfo = null, e.elementRects = [];
  }
};
function Sv(t, e) {
  return [
    t[0] * e[0],
    t[1] * e[1]
  ];
}
function pt() {
  for (var t = [], e = 0; e < arguments.length; e++)
    t[e] = arguments[e];
  return md.apply(void 0, K([Bi], O(t), !1));
}
function Ul(t) {
  t();
}
function Dv(t) {
  return !t || t === "none" ? [1, 0, 0, 1, 0, 0] : Pe(t) ? t : ln(t);
}
function rn(t, e, r) {
  return Zn(e, cr(r, e), t, cr(r.map(function(n) {
    return -n;
  }), e));
}
function Ev(t, e, r) {
  if (e === "%") {
    var n = Xi(t.ownerSVGElement);
    return n[r ? "width" : "height"] / 100;
  }
  return 1;
}
function Pv(t) {
  var e = Mv(qi(t, ":before"));
  return e.map(function(r, n) {
    var a = fn(r), i = a.value, o = a.unit;
    return i * Ev(t, o, n === 0);
  });
}
function na(t) {
  return t ? t.split(" ") : ["0", "0"];
}
function Mv(t) {
  return na(t.transformOrigin);
}
function Kl(t) {
  var e = ce(t), r = e("transform");
  if (r && r !== "none")
    return r;
  if ("transform" in t) {
    var n = t.transform, a = n.baseVal;
    if (!a)
      return "";
    var i = a.length;
    if (!i)
      return "";
    for (var o = [], s = function(u) {
      var d = a[u].matrix;
      o.push("matrix(".concat(["a", "b", "c", "d", "e", "f"].map(function(f) {
        return d[f];
      }).join(", "), ")"));
    }, l = 0; l < i; ++l)
      s(l);
    return o.join(" ");
  }
  return "";
}
function dn(t, e, r, n, a) {
  var i, o, s = Ei(t) || tr(t), l = !1, u, d;
  if (!t || r)
    u = t;
  else {
    var f = (i = t?.assignedSlot) === null || i === void 0 ? void 0 : i.parentElement, c = t.parentElement;
    f ? (l = !0, d = c, u = f) : u = c;
  }
  for (var v = !1, g = t === e || u === e, h = "relative", m = 1, b = parseFloat(a?.("zoom")) || 1, x = a?.("position"); u && u !== s; ) {
    e === u && (g = !0);
    var C = ce(u), w = u.tagName.toLowerCase(), M = Kl(u), S = C("willChange"), E = parseFloat(C("zoom")) || 1;
    if (h = C("position"), n && E !== 1) {
      m = E;
      break;
    }
    if (
      // offsetParent is the parentElement if the target's zoom is not 1 and not absolute.
      !r && n && b !== 1 && x && x !== "absolute" || w === "svg" || w === "foreignobject" || h !== "static" || M && M !== "none" || S === "transform"
    )
      break;
    var T = (o = t?.assignedSlot) === null || o === void 0 ? void 0 : o.parentNode, R = u.parentNode;
    T && (l = !0, d = R);
    var $ = R;
    if ($ && $.nodeType === 11) {
      u = $.host, v = !0, h = ce(u)("position");
      break;
    }
    u = $, h = "relative";
  }
  return {
    offsetZoom: m,
    hasSlot: l,
    parentSlotElement: d,
    isCustomElement: v,
    isStatic: h === "static",
    isEnd: g || !u || u === s,
    offsetParent: u || s
  };
}
function Tv(t, e) {
  var r, n = t.tagName.toLowerCase(), a = t.offsetLeft, i = t.offsetTop, o = ce(t), s = la(a), l = !s, u, d;
  return !l && (n !== "svg" || t.ownerSVGElement) ? (u = gl ? Pv(t) : na(o("transformOrigin")).map(function(f) {
    return parseFloat(f);
  }), d = u.slice(), l = !0, n === "svg" ? (a = 0, i = 0) : (r = O($v(t, u, t === e && e.tagName.toLowerCase() === "g"), 4), a = r[0], i = r[1], u[0] = r[2], u[1] = r[3])) : (u = na(o("transformOrigin")).map(function(f) {
    return parseFloat(f);
  }), d = u.slice()), {
    tagName: n,
    isSVG: s,
    hasOffset: l,
    offset: [a || 0, i || 0],
    origin: u,
    targetOrigin: d
  };
}
function Zl(t, e) {
  var r = ce(t), n = ce(tr(t)), a = n("position");
  if (!e && (!a || a === "static"))
    return [0, 0];
  var i = parseInt(n("marginLeft"), 10), o = parseInt(n("marginTop"), 10);
  return r("position") === "absolute" && ((r("top") !== "auto" || r("bottom") !== "auto") && (o = 0), (r("left") !== "auto" || r("right") !== "auto") && (i = 0)), [i, o];
}
function gi(t) {
  t.forEach(function(e) {
    var r = e.matrix;
    r && (e.matrix = Me(r, 3, 4));
  });
}
function kv(t) {
  for (var e = t.parentElement, r = !1, n = tr(t); e; ) {
    var a = qi(e).transform;
    if (a && a !== "none") {
      r = !0;
      break;
    }
    if (e === n)
      break;
    e = e.parentElement;
  }
  return {
    fixedContainer: e || n,
    hasTransform: r
  };
}
function ba(t, e) {
  return e === void 0 && (e = t.length > 9), "".concat(e ? "matrix3d" : "matrix", "(").concat(sl(t, !e).join(","), ")");
}
function Xi(t) {
  var e = t.clientWidth, r = t.clientHeight;
  if (!t)
    return { x: 0, y: 0, width: 0, height: 0, clientWidth: e, clientHeight: r };
  var n = t.viewBox, a = n && n.baseVal || { x: 0, y: 0, width: 0, height: 0 };
  return {
    x: a.x,
    y: a.y,
    width: a.width || e,
    height: a.height || r,
    clientWidth: e,
    clientHeight: r
  };
}
function Rv(t, e) {
  var r, n = Xi(t), a = n.width, i = n.height, o = n.clientWidth, s = n.clientHeight, l = o / a, u = s / i, d = t.preserveAspectRatio.baseVal, f = d.align, c = d.meetOrSlice, v = [0, 0], g = [l, u], h = [0, 0];
  if (f !== 1) {
    var m = (f - 2) % 3, b = Math.floor((f - 2) / 3);
    v[0] = a * m / 2, v[1] = i * b / 2;
    var x = c === 2 ? Math.max(u, l) : Math.min(l, u);
    g[0] = x, g[1] = x, h[0] = (o - a) / 2 * m, h[1] = (s - i) / 2 * b;
  }
  var C = Ii(g, e);
  return r = O(h, 2), C[e * (e - 1)] = r[0], C[e * (e - 1) + 1] = r[1], rn(C, e, v);
}
function $v(t, e, r) {
  var n = t.tagName.toLowerCase();
  if (!t.getBBox || !r && n === "g")
    return [0, 0, 0, 0];
  var a = ce(t), i = a("transform-box") === "fill-box", o = t.getBBox(), s = Xi(t.ownerSVGElement), l = o.x, u = o.y;
  n === "foreignobject" && !l && !u && (l = parseFloat(t.getAttribute("x")) || 0, u = parseFloat(t.getAttribute("y")) || 0);
  var d = l - s.x, f = u - s.y, c = i ? e[0] : e[0] - d, v = i ? e[1] : e[1] - f;
  return [d, f, c, v];
}
function Nt(t, e, r) {
  return ee(t, dr(e, r), r);
}
function gr(t, e, r, n) {
  return [[0, 0], [e, 0], [0, r], [e, r]].map(function(a) {
    return Nt(t, a, n);
  });
}
function me(t) {
  var e = t.map(function(u) {
    return u[0];
  }), r = t.map(function(u) {
    return u[1];
  }), n = Math.min.apply(Math, K([], O(e), !1)), a = Math.min.apply(Math, K([], O(r), !1)), i = Math.max.apply(Math, K([], O(e), !1)), o = Math.max.apply(Math, K([], O(r), !1)), s = i - n, l = o - a;
  return {
    left: n,
    top: a,
    right: i,
    bottom: o,
    width: s,
    height: l
  };
}
function Qo(t, e, r, n) {
  var a = gr(t, e, r, n);
  return me(a);
}
function Iv(t, e, r, n, a) {
  var i, o = t.target, s = t.origin, l = e.matrix, u = Ql(o), d = u.offsetWidth, f = u.offsetHeight, c = r.getBoundingClientRect(), v = [0, 0];
  r === tr(r) && (v = Zl(o, !0));
  for (var g = o.getBoundingClientRect(), h = g.left - c.left + r.scrollLeft - (r.clientLeft || 0) + v[0], m = g.top - c.top + r.scrollTop - (r.clientTop || 0) + v[1], b = g.width, x = g.height, C = Zn(n, a, l), w = Qo(C, d, f, n), M = w.left, S = w.top, E = w.width, T = w.height, R = Nt(C, s, n), $ = gt(R, [M, S]), _ = [
    h + $[0] * b / E,
    m + $[1] * x / T
  ], B = [0, 0], A = 0; ++A < 10; ) {
    var G = Oe(a, n);
    i = O(gt(Nt(G, _, n), Nt(G, R, n)), 2), B[0] = i[0], B[1] = i[1];
    var N = Zn(n, a, cr(B, n), l), W = Qo(N, d, f, n), X = W.left, V = W.top, j = X - h, U = V - m;
    if (Y(j) < 2 && Y(U) < 2)
      break;
    _[0] -= j, _[1] -= U;
  }
  return B.map(function(F) {
    return Math.round(F);
  });
}
function Ov(t, e, r) {
  var n = t.length === 16, a = n ? 4 : 3, i = e.map(function(l) {
    return Nt(t, l, a);
  }), o = r.left, s = r.top;
  return i.map(function(l) {
    return [l[0] + o, l[1] + s];
  });
}
function ye(t) {
  return Math.sqrt(t[0] * t[0] + t[1] * t[1]);
}
function Jl(t, e) {
  return ye([
    e[0] - t[0],
    e[1] - t[1]
  ]);
}
function Zr(t, e, r, n) {
  r === void 0 && (r = 1), n === void 0 && (n = Vt(t, e));
  var a = Jl(t, e);
  return {
    transform: "translateY(-50%) translate(".concat(t[0], "px, ").concat(t[1], "px) rotate(").concat(n, "rad) scaleY(").concat(r, ")"),
    width: "".concat(a, "px")
  };
}
function aa(t, e) {
  for (var r = [], n = 2; n < arguments.length; n++)
    r[n - 2] = arguments[n];
  var a = r.length, i = r.reduce(function(s, l) {
    return s + l[0];
  }, 0) / a, o = r.reduce(function(s, l) {
    return s + l[1];
  }, 0) / a;
  return {
    transform: "translateZ(0px) translate(".concat(i, "px, ").concat(o, "px) rotate(").concat(t, "rad) scale(").concat(e, ")")
  };
}
function vr(t, e) {
  var r = t[e];
  return Pe(r) ? I(I({}, t), r) : t;
}
function Ql(t) {
  var e = t && !la(t.offsetWidth), r = 0, n = 0, a = 0, i = 0, o = 0, s = 0, l = 0, u = 0, d = 0, f = 0, c = 0, v = 0, g = 1 / 0, h = 1 / 0, m = 1 / 0, b = 1 / 0, x = 0, C = 0, w = !1;
  if (t)
    if (!e && t.ownerSVGElement) {
      var M = t.getBBox();
      w = !0, r = M.width, n = M.height, o = r, s = n, l = r, u = n, a = r, i = n;
    } else {
      var S = ce(t), E = t.style, T = S("boxSizing") === "border-box", R = parseFloat(S("borderLeftWidth")) || 0, $ = parseFloat(S("borderRightWidth")) || 0, _ = parseFloat(S("borderTopWidth")) || 0, B = parseFloat(S("borderBottomWidth")) || 0, A = parseFloat(S("paddingLeft")) || 0, G = parseFloat(S("paddingRight")) || 0, N = parseFloat(S("paddingTop")) || 0, W = parseFloat(S("paddingBottom")) || 0, X = A + G, V = N + W, j = R + $, U = _ + B, F = X + j, rt = V + U, et = S("position"), J = 0, nt = 0;
      if ("clientLeft" in t) {
        var tt = null;
        if (et === "absolute") {
          var Z = dn(t, tr(t));
          tt = Z.offsetParent;
        } else
          tt = t.parentElement;
        if (tt) {
          var vt = ce(tt);
          J = parseFloat(vt("width")), nt = parseFloat(vt("height"));
        }
      }
      d = Math.max(X, Ot(S("minWidth"), J) || 0), f = Math.max(V, Ot(S("minHeight"), nt) || 0), g = Ot(S("maxWidth"), J), h = Ot(S("maxHeight"), nt), isNaN(g) && (g = 1 / 0), isNaN(h) && (h = 1 / 0), x = Ot(E.width, 0) || 0, C = Ot(E.height, 0) || 0, o = parseFloat(S("width")) || 0, s = parseFloat(S("height")) || 0, l = Y(o - x) < 1 ? qa(d, x || o, g) : o, u = Y(s - C) < 1 ? qa(f, C || s, h) : s, r = l, n = u, a = l, i = u, T ? (m = g, b = h, c = d, v = f, l = r - F, u = n - rt) : (m = g + F, b = h + rt, c = d + F, v = f + rt, r = l + F, n = u + rt), a = l + X, i = u + V;
    }
  return {
    svg: w,
    offsetWidth: r,
    offsetHeight: n,
    clientWidth: a,
    clientHeight: i,
    contentWidth: l,
    contentHeight: u,
    inlineCSSWidth: x,
    inlineCSSHeight: C,
    cssWidth: o,
    cssHeight: s,
    minWidth: d,
    minHeight: f,
    maxWidth: g,
    maxHeight: h,
    minOffsetWidth: c,
    minOffsetHeight: v,
    maxOffsetWidth: m,
    maxOffsetHeight: b
  };
}
function tu(t, e) {
  return Vt(e > 0 ? t[0] : t[1], e > 0 ? t[1] : t[0]);
}
function Gn() {
  return {
    left: 0,
    top: 0,
    width: 0,
    height: 0,
    right: 0,
    bottom: 0,
    clientLeft: 0,
    clientTop: 0,
    clientWidth: 0,
    clientHeight: 0,
    scrollWidth: 0,
    scrollHeight: 0
  };
}
function eu(t, e) {
  var r = t === tr(t) || t === Ei(t), n = {
    clientLeft: t.clientLeft,
    clientTop: t.clientTop,
    clientWidth: t.clientWidth,
    clientHeight: t.clientHeight,
    scrollWidth: t.scrollWidth,
    scrollHeight: t.scrollHeight,
    overflow: !1
  };
  return r && (n.clientHeight = Math.max(e.height, n.clientHeight), n.scrollHeight = Math.max(e.height, n.scrollHeight)), n.overflow = ce(t)("overflow") !== "visible", I(I({}, e), n);
}
function Ya(t, e, r, n) {
  var a = t.left, i = t.right, o = t.top, s = t.bottom, l = e.top, u = e.left, d = {
    left: u + a,
    top: l + o,
    right: u + i,
    bottom: l + s,
    width: i - a,
    height: s - o
  };
  return r && n ? eu(r, d) : d;
}
function nn(t, e) {
  var r = 0, n = 0, a = 0, i = 0;
  if (t) {
    var o = t.getBoundingClientRect();
    r = o.left, n = o.top, a = o.width, i = o.height;
  }
  var s = {
    left: r,
    top: n,
    width: a,
    height: i,
    right: r + a,
    bottom: n + i
  };
  return t && e ? eu(t, s) : s;
}
function Av(t) {
  var e = t.props, r = e.groupable, n = e.svgOrigin, a = t.getState(), i = a.offsetWidth, o = a.offsetHeight, s = a.svg, l = a.transformOrigin;
  return !r && s && n ? Ji(n, i, o) : l;
}
function ru(t, e, r, n) {
  var a;
  if (t)
    a = t;
  else if (e)
    a = [0, 0];
  else {
    var i = r.target;
    a = nu(i, n);
  }
  return a;
}
function nu(t, e) {
  if (t) {
    var r = t.getAttribute("data-rotation") || "", n = t.getAttribute("data-direction");
    if (e.deg = r, !!n) {
      var a = [0, 0];
      return n.indexOf("w") > -1 && (a[0] = -1), n.indexOf("e") > -1 && (a[0] = 1), n.indexOf("n") > -1 && (a[1] = -1), n.indexOf("s") > -1 && (a[1] = 1), a;
    }
  }
}
function ji(t, e) {
  return [
    $t(e, t[0]),
    $t(e, t[1]),
    $t(e, t[2]),
    $t(e, t[3])
  ];
}
function be(t) {
  var e = t.left, r = t.top, n = t.pos1, a = t.pos2, i = t.pos3, o = t.pos4;
  return ji([n, a, i, o], [e, r]);
}
function hi(t, e) {
  t[e ? "controlAbles" : "targetAbles"].forEach(function(r) {
    r.unset && r.unset(t);
  });
}
function Dr(t, e) {
  var r = e ? "controlGesto" : "targetGesto", n = t[r];
  n?.isIdle() === !1 && hi(t, e), n?.unset(), t[r] = null;
}
function ie(t, e) {
  if (e) {
    var r = Nr(e);
    r.nextStyle = I(I({}, r.nextStyle), t);
  }
  return {
    style: t,
    cssText: He(t).map(function(n) {
      return "".concat(Xn(n, "-"), ": ").concat(t[n], ";");
    }).join("")
  };
}
function au(t, e, r) {
  var n = e.afterTransform || e.transform;
  return I(I({}, ie(I(I(I({}, t.style), e.style), { transform: n }), r)), { afterTransform: n, transform: t.transform });
}
function Et(t, e, r, n) {
  var a = e.datas;
  a.datas || (a.datas = {});
  var i = I(I({}, r), { target: t.state.target, clientX: e.clientX, clientY: e.clientY, inputEvent: e.inputEvent, currentTarget: t, moveable: t, datas: a.datas, isRequest: e.isRequest, isRequestChild: e.isRequestChild, isFirstDrag: !!e.isFirstDrag, isTrusted: e.isTrusted !== !1, stopAble: function() {
    a.isEventStart = !1;
  }, stopDrag: function() {
    var o;
    (o = e.stop) === null || o === void 0 || o.call(e);
  } });
  return a.isStartEvent ? n || (a.lastEvent = i) : a.isStartEvent = !0, i;
}
function ve(t, e, r) {
  var n = e.datas, a = "isDrag" in r ? r.isDrag : e.isDrag;
  return n.datas || (n.datas = {}), I(I({ isDrag: a }, r), { moveable: t, target: t.state.target, clientX: e.clientX, clientY: e.clientY, inputEvent: e.inputEvent, currentTarget: t, lastEvent: n.lastEvent, isDouble: e.isDouble, datas: n.datas, isFirstDrag: !!e.isFirstDrag });
}
function xa(t, e, r) {
  t._emitter.on(e, r);
}
function it(t, e, r, n, a) {
  return t.triggerEvent(e, r, n, a);
}
function qi(t, e) {
  return Ue(t).getComputedStyle(t, e);
}
function Nn(t, e, r) {
  var n = {}, a = {};
  return t.filter(function(i) {
    var o = i.name;
    if (n[o] || !e.some(function(s) {
      return i[s];
    }))
      return !1;
    if (!r && i.ableGroup) {
      if (a[i.ableGroup])
        return !1;
      a[i.ableGroup] = !0;
    }
    return n[o] = !0, !0;
  });
}
function mi(t, e) {
  return t === e || t == null && e == null;
}
function ts() {
  for (var t = [], e = 0; e < arguments.length; e++)
    t[e] = arguments[e];
  for (var r = t.length - 1, n = 0; n < r; ++n) {
    var a = t[n];
    if (!la(a))
      return a;
  }
  return t[r];
}
function iu(t, e) {
  var r = [], n = [];
  return t.forEach(function(a, i) {
    var o = e(a, i, t), s = n.indexOf(o), l = r[s] || [];
    s === -1 && (n.push(o), r.push(l)), l.push(a);
  }), r;
}
function _v(t, e) {
  var r = [], n = {};
  return t.forEach(function(a, i) {
    var o = e(a, i, t), s = n[o];
    s || (s = [], n[o] = s, r.push(s)), s.push(a);
  }), r;
}
function ou(t) {
  return t.reduce(function(e, r) {
    return e.concat(r);
  }, []);
}
function Or() {
  for (var t = [], e = 0; e < arguments.length; e++)
    t[e] = arguments[e];
  return t.sort(function(r, n) {
    return Y(n) - Y(r);
  }), t[0];
}
function Ar(t, e, r) {
  return ee(Oe(t, r), dr(e, r), r);
}
function Bv(t, e) {
  var r, n = t.is3d, a = t.rootMatrix, i = n ? 4 : 3;
  return r = O(Ar(a, [e.distX, e.distY], i), 2), e.distX = r[0], e.distY = r[1], e;
}
function he(t, e, r, n) {
  if (!r[0] && !r[1])
    return e;
  var a = Nt(t, [Ko(r[0] || 1), 0], n), i = Nt(t, [0, Ko(r[1] || 1)], n), o = Nt(t, [
    r[0] / ye(a),
    r[1] / ye(i)
  ], n);
  return $t(e, o);
}
function we(t, e, r) {
  return r ? "".concat(t / e * 100, "%") : "".concat(t, "px");
}
function ia(t) {
  return Y(t) <= oe ? 0 : t;
}
function Ui(t) {
  return function(e) {
    if (!e.isDragging(t))
      return "";
    var r = Ef(e, t), n = r.deg;
    return n ? pt("view-control-rotation".concat(n)) : "";
  };
}
function Ki(t, e) {
  return e === void 0 && (e = [t]), function(r, n) {
    if (n.isRequest)
      return e.some(function(i) {
        return n.requestAble === i;
      }) ? n.parentDirection : !1;
    var a = n.inputEvent.target;
    return Ut(a, pt("direction")) && (!t || Ut(a, pt(t)));
  };
}
function zv(t, e, r) {
  var n, a = Rr(t, {
    "x%": function(M) {
      return M / 100 * e.offsetWidth;
    },
    "y%": function(M) {
      return M / 100 * e.offsetHeight;
    }
  }), i = t.slice(0, r < 0 ? void 0 : r), o = t.slice(0, r < 0 ? void 0 : r + 1), s = t[r] || "", l = r < 0 ? [] : t.slice(r), u = r < 0 ? [] : t.slice(r + 1), d = a.slice(0, r < 0 ? void 0 : r), f = a.slice(0, r < 0 ? void 0 : r + 1), c = (n = a[r]) !== null && n !== void 0 ? n : Rr([""])[0], v = r < 0 ? [] : a.slice(r), g = r < 0 ? [] : a.slice(r + 1), h = c ? [c] : [], m = xr(d), b = xr(f), x = xr(v), C = xr(g), w = At(m, x, 4);
  return {
    transforms: t,
    beforeFunctionMatrix: m,
    beforeFunctionMatrix2: b,
    targetFunctionMatrix: xr(h),
    afterFunctionMatrix: x,
    afterFunctionMatrix2: C,
    allFunctionMatrix: w,
    beforeFunctions: d,
    beforeFunctions2: f,
    targetFunction: h[0],
    afterFunctions: v,
    afterFunctions2: g,
    beforeFunctionTexts: i,
    beforeFunctionTexts2: o,
    targetFunctionText: s,
    afterFunctionTexts: l,
    afterFunctionTexts2: u
  };
}
function Gv(t) {
  return !t || !Pe(t) || zr(t) ? !1 : Xt(t) || "length" in t;
}
function Ie(t, e) {
  return t ? zr(t) ? t : ue(t) ? e ? document.querySelector(t) : t : wi(t) ? t() : Ns(t) ? t : "current" in t ? t.current : t : null;
}
function Zi(t, e) {
  if (!t)
    return [];
  var r = Gv(t) ? [].slice.call(t) : [t];
  return r.reduce(function(n, a) {
    return ue(a) && e ? K(K([], O(n), !1), O([].slice.call(document.querySelectorAll(a))), !1) : (Xt(a) ? n.push(Zi(a, e)) : n.push(Ie(a, e)), n);
  }, []);
}
function Nv(t, e, r) {
  var n = Vt(t, e) / Math.PI * 180;
  return n = r >= 0 ? n : 180 - n, n = n >= 0 ? n : 360 + n, n;
}
function es(t, e) {
  var r = t.rootMatrix, n = t.is3d, a = n ? 4 : 3, i = Oe(r, a);
  return n || (i = Me(i, 3, 4)), i[12] = 0, i[13] = 0, i[14] = 0, Cc(i, e);
}
function su(t, e, r, n, a) {
  var i = O(t, 2), o = i[0], s = i[1], l = 0, u = 0;
  if (a && o && s) {
    var d = Vt([0, 0], e), f = Vt([0, 0], n), c = ye(e), v = Math.cos(d - f) * c;
    if (!n[0])
      u = v, l = u * r;
    else if (!n[1])
      l = v, u = l / r;
    else {
      var g = n[0] * o, h = n[1] * s, m = Math.atan2(g + e[0], h + e[1]), b = Math.atan2(g, h);
      m < 0 && (m += Math.PI * 2), b < 0 && (b += Math.PI * 2);
      var x = 0;
      Y(m - b) < Math.PI / 2 || Y(m - b) > Math.PI / 2 * 3 || (b += Math.PI), x = m - b, x > Math.PI * 2 ? x -= Math.PI * 2 : x > Math.PI ? x = 2 * Math.PI - x : x < -Math.PI && (x = -2 * Math.PI - x);
      var C = ye([g + e[0], h + e[1]]) * Math.cos(x);
      l = C * Math.sin(b) - g, u = C * Math.cos(b) - h, n[0] < 0 && (l *= -1), n[1] < 0 && (u *= -1);
    }
  } else
    l = n[0] * e[0], u = n[1] * e[1];
  return [l, u];
}
function lu(t, e, r, n) {
  var a, i = r.ratio, o = r.startOffsetWidth, s = r.startOffsetHeight, l = 0, u = 0, d = n.distX, f = n.distY, c = n.pinchScale, v = n.parentDistance, g = n.parentDist, h = n.parentScale, m = r.fixedDirection, b = [0, 1].map(function(E) {
    return Y(t[E] - m[E]);
  }), x = [0, 1].map(function(E) {
    var T = b[E];
    return T !== 0 && (T = 2 / T), T;
  });
  if (g)
    l = g[0], u = g[1], e && (l ? u || (u = l / i) : l = u * i);
  else if (kr(c))
    l = (c - 1) * o, u = (c - 1) * s;
  else if (h)
    l = (h[0] - 1) * o, u = (h[1] - 1) * s;
  else if (v) {
    var C = o * b[0], w = s * b[1], M = ye([C, w]);
    l = v / M * C * x[0], u = v / M * w * x[1];
  } else {
    var S = Ae({ datas: r, distX: d, distY: f });
    S = x.map(function(E, T) {
      return S[T] * E;
    }), a = O(su([o, s], S, i, t, e), 2), l = a[0], u = a[1];
  }
  return {
    // direction,
    // sizeDirection,
    distWidth: l,
    distHeight: u
  };
}
function yi(t, e) {
  if (e) {
    if (t === "left")
      return { x: "0%", y: "50%" };
    if (t === "top")
      return { x: "50%", y: "50%" };
    if (t === "center")
      return { x: "50%", y: "50%" };
    if (t === "right")
      return { x: "100%", y: "50%" };
    if (t === "bottom")
      return { x: "50%", y: "100%" };
    var r = O(t.split(" "), 2), n = r[0], a = r[1], i = yi(n || ""), o = yi(a || ""), s = I(I({}, i), o), l = {
      x: "50%",
      y: "50%"
    };
    return s.x && (l.x = s.x), s.y && (l.y = s.y), s.value && (s.x && !s.y && (l.y = s.value), !s.x && s.y && (l.x = s.value)), l;
  }
  return t === "left" ? { x: "0%" } : t === "right" ? { x: "100%" } : t === "top" ? { y: "0%" } : t === "bottom" ? { y: "100%" } : t ? t === "center" ? { value: "50%" } : { value: t } : {};
}
function Ji(t, e, r) {
  var n = yi(t, !0), a = n.x, i = n.y;
  return [
    Ot(a, e) || 0,
    Ot(i, r) || 0
  ];
}
function Lv(t, e, r) {
  var n = t.map(function(i) {
    return gt(i, e);
  }), a = n.map(function(i) {
    return hn(i, r);
  });
  return {
    prev: n,
    next: a,
    result: a.map(function(i) {
      return $t(i, e);
    })
  };
}
function uu(t, e) {
  return t.length === e.length && t.every(function(r, n) {
    var a = e[n], i = Xt(r), o = Xt(a);
    return i && o ? uu(r, a) : !i && !o ? r === a : !1;
  });
}
function Er(t, e, r, n, a) {
  var i = t._store, o = i[e];
  if (!(e in i))
    if (a != null)
      i[e] = a, o = a;
    else
      return i[e] = r, r;
  return o === r || n(o) === n(r) ? o : (i[e] = r, r);
}
function ae(t) {
  return t >= 0 ? 1 : -1;
}
function Y(t) {
  return Math.abs(t);
}
function Xa(t, e) {
  return Ad(t).map(function(r) {
    return e(r);
  });
}
function du(t) {
  return kr(t) ? {
    top: t,
    left: t,
    right: t,
    bottom: t
  } : {
    left: t.left || 0,
    top: t.top || 0,
    right: t.right || 0,
    bottom: t.bottom || 0
  };
}
var Fv = bn("pinchable", {
  props: [
    "pinchable"
  ],
  events: [
    "pinchStart",
    "pinch",
    "pinchEnd",
    "pinchGroupStart",
    "pinchGroup",
    "pinchGroupEnd"
  ],
  dragStart: function() {
    return !0;
  },
  pinchStart: function(t, e) {
    var r = e.datas, n = e.targets, a = e.angle, i = e.originalDatas, o = t.props, s = o.pinchable, l = o.ables;
    if (!s)
      return !1;
    var u = "onPinch".concat(n ? "Group" : "", "Start"), d = "drag".concat(n ? "Group" : "", "ControlStart"), f = (s === !0 ? t.controlAbles : l.filter(function(h) {
      return s.indexOf(h.name) > -1;
    })).filter(function(h) {
      return h.canPinch && h[d];
    }), c = Et(t, e, {});
    n && (c.targets = n);
    var v = it(t, u, c);
    r.isPinch = v !== !1, r.ables = f;
    var g = r.isPinch;
    return g ? (f.forEach(function(h) {
      if (i[h.name] = i[h.name] || {}, !!h[d]) {
        var m = I(I({}, e), { datas: i[h.name], parentRotate: a, isPinch: !0 });
        h[d](t, m);
      }
    }), t.state.snapRenderInfo = {
      request: e.isRequest,
      direction: [0, 0]
    }, g) : !1;
  },
  pinch: function(t, e) {
    var r = e.datas, n = e.scale, a = e.distance, i = e.originalDatas, o = e.inputEvent, s = e.targets, l = e.angle;
    if (r.isPinch) {
      var u = a * (1 - 1 / n), d = Et(t, e, {});
      s && (d.targets = s);
      var f = "onPinch".concat(s ? "Group" : "");
      it(t, f, d);
      var c = r.ables, v = "drag".concat(s ? "Group" : "", "Control");
      return c.forEach(function(g) {
        g[v] && g[v](t, I(I({}, e), { datas: i[g.name], inputEvent: o, resolveMatrix: !0, pinchScale: n, parentDistance: u, parentRotate: l, isPinch: !0 }));
      }), d;
    }
  },
  pinchEnd: function(t, e) {
    var r = e.datas, n = e.isPinch, a = e.inputEvent, i = e.targets, o = e.originalDatas;
    if (r.isPinch) {
      var s = "onPinch".concat(i ? "Group" : "", "End"), l = ve(t, e, { isDrag: n });
      i && (l.targets = i), it(t, s, l);
      var u = r.ables, d = "drag".concat(i ? "Group" : "", "ControlEnd");
      return u.forEach(function(f) {
        f[d] && f[d](t, I(I({}, e), { isDrag: n, datas: o[f.name], inputEvent: a, isPinch: !0 }));
      }), n;
    }
  },
  pinchGroupStart: function(t, e) {
    return this.pinchStart(t, I(I({}, e), { targets: t.props.targets }));
  },
  pinchGroup: function(t, e) {
    return this.pinch(t, I(I({}, e), { targets: t.props.targets }));
  },
  pinchGroupEnd: function(t, e) {
    return this.pinchEnd(t, I(I({}, e), { targets: t.props.targets }));
  }
}), rs = Ki("scalable"), Hv = {
  name: "scalable",
  ableGroup: "size",
  canPinch: !0,
  props: [
    "scalable",
    "throttleScale",
    "renderDirections",
    "keepRatio",
    "edge",
    "displayAroundControls"
  ],
  events: [
    "scaleStart",
    "beforeScale",
    "scale",
    "scaleEnd",
    "scaleGroupStart",
    "beforeScaleGroup",
    "scaleGroup",
    "scaleGroupEnd"
  ],
  render: Rl("scalable"),
  dragControlCondition: rs,
  viewClassName: Ui("scalable"),
  dragControlStart: function(t, e) {
    var r = e.datas, n = e.isPinch, a = e.inputEvent, i = e.parentDirection, o = ru(i, n, a, r), s = t.state, l = s.width, u = s.height, d = s.targetTransform, f = s.target, c = s.pos1, v = s.pos2, g = s.pos4;
    if (!o || !f)
      return !1;
    n || pr(t, e), r.datas = {}, r.transform = d, r.prevDist = [1, 1], r.direction = o, r.startOffsetWidth = l, r.startOffsetHeight = u, r.startValue = [1, 1];
    var h = !o[0] && !o[1] || o[0] || !o[1];
    ga(t, e, "scale"), r.isWidth = h;
    function m(S) {
      r.ratio = S && isFinite(S) ? S : 0;
    }
    r.startPositions = be(t.state);
    function b(S) {
      var E = Hl(r.startPositions, S);
      r.fixedDirection = E.fixedDirection, r.fixedPosition = E.fixedPosition, r.fixedOffset = E.fixedOffset;
    }
    r.setFixedDirection = b, m(Ne(c, v) / Ne(v, g)), b([-o[0], -o[1]]);
    var x = function(S) {
      r.minScaleSize = S;
    }, C = function(S) {
      r.maxScaleSize = S;
    };
    x([-1 / 0, -1 / 0]), C([1 / 0, 1 / 0]);
    var w = Et(t, e, I(I({ direction: o, set: function(S) {
      r.startValue = S;
    }, setRatio: m, setFixedDirection: b, setMinScaleSize: x, setMaxScaleSize: C }, pa(t, e)), { dragStart: ne.dragStart(t, new $r().dragStart([0, 0], e)) })), M = it(t, "onScaleStart", w);
    return r.startFixedDirection = r.fixedDirection, M !== !1 && (r.isScale = !0, t.state.snapRenderInfo = {
      request: e.isRequest,
      direction: o
    }), r.isScale ? w : !1;
  },
  dragControl: function(t, e) {
    fa(t, e, "scale");
    var r = e.datas, n = e.parentKeepRatio, a = e.parentFlag, i = e.isPinch, o = e.dragClient, s = e.isRequest, l = e.useSnap, u = e.resolveMatrix, d = r.prevDist, f = r.direction, c = r.startOffsetWidth, v = r.startOffsetHeight, g = r.isScale, h = r.startValue, m = r.isWidth, b = r.ratio;
    if (!g)
      return !1;
    var x = t.props, C = x.throttleScale, w = x.parentMoveable, M = f;
    !f[0] && !f[1] && (M = [1, 1]);
    var S = b && (n ?? x.keepRatio) || !1, E = t.state, T = [
      h[0],
      h[1]
    ];
    function R() {
      var Q = lu(M, S, r, e), ut = Q.distWidth, Tt = Q.distHeight, yt = c ? (c + ut) / c : 1, ct = v ? (v + Tt) / v : 1;
      h[0] || (T[0] = ut / c), h[1] || (T[1] = Tt / v);
      var wt = (M[0] || S ? yt : 1) * T[0], L = (M[1] || S ? ct : 1) * T[1];
      return wt === 0 && (wt = ae(d[0]) * An), L === 0 && (L = ae(d[1]) * An), [wt, L];
    }
    var $ = R();
    if (!i && t.props.groupable) {
      var _ = E.snapRenderInfo || {}, B = _.direction;
      Xt(B) && (B[0] || B[1]) && (E.snapRenderInfo = { direction: f, request: e.isRequest });
    }
    it(t, "onBeforeScale", Et(t, e, {
      scale: $,
      setFixedDirection: function(Q) {
        return r.setFixedDirection(Q), $ = R(), $;
      },
      startFixedDirection: r.startFixedDirection,
      setScale: function(Q) {
        $ = Q;
      }
    }, !0));
    var A = [
      $[0] / T[0],
      $[1] / T[1]
    ], G = o, N = [0, 0], W = ae(A[0] * A[1]), X = !o && !a && i;
    if (X || u ? G = Ni(t, r.targetAllTransform, [0, 0], [0, 0], r) : o || (G = r.fixedPosition), i || (N = bv(t, A, f, !l && s, r)), S) {
      M[0] && M[1] && N[0] && N[1] && (Math.abs(N[0] * c) > Math.abs(N[1] * v) ? N[1] = 0 : N[0] = 0);
      var V = !N[0] && !N[1];
      if (V && (m ? A[0] = Ct(A[0] * T[0], C) / T[0] : A[1] = Ct(A[1] * T[1], C) / T[1]), M[0] && !M[1] || N[0] && !N[1] || V && m) {
        A[0] += N[0];
        var j = c * A[0] * T[0] / b;
        A[1] = ae(W * A[0]) * Y(j / v / T[1]);
      } else if (!M[0] && M[1] || !N[0] && N[1] || V && !m) {
        A[1] += N[1];
        var U = v * A[1] * T[1] * b;
        A[0] = ae(W * A[1]) * Y(U / c / T[0]);
      }
    } else
      A[0] += N[0], A[1] += N[1], N[0] || (A[0] = Ct(A[0] * T[0], C) / T[0]), N[1] || (A[1] = Ct(A[1] * T[1], C) / T[1]);
    A[0] === 0 && (A[0] = ae(d[0]) * An), A[1] === 0 && (A[1] = ae(d[1]) * An), $ = Sv(A, [T[0], T[1]]);
    var F = [
      c,
      v
    ], rt = [
      c * $[0],
      v * $[1]
    ];
    rt = As(rt, r.minScaleSize, r.maxScaleSize, S ? b : !1), $ = Xa(2, function(Q) {
      return F[Q] ? rt[Q] / F[Q] : rt[Q];
    }), A = Xa(2, function(Q) {
      return $[Q] / T[Q];
    });
    var et = Xa(2, function(Q) {
      return d[Q] ? A[Q] / d[Q] : A[Q];
    }), J = "scale(".concat(A.join(", "), ")"), nt = "scale(".concat($.join(", "), ")"), tt = va(r, nt, J), Z = !h[0] || !h[1], vt = bf(t, Z ? nt : J, r.fixedDirection, G, r.fixedOffset, r, Z), xt = X ? vt : gt(vt, r.prevInverseDist || [0, 0]);
    if (r.prevDist = A, r.prevInverseDist = vt, $[0] === d[0] && $[1] === d[1] && xt.every(function(Q) {
      return !Q;
    }) && !w && !X)
      return !1;
    var Mt = Et(t, e, I({ offsetWidth: c, offsetHeight: v, direction: f, scale: $, dist: A, delta: et, isPinch: !!i }, Dl(t, tt, xt, i, e)));
    return it(t, "onScale", Mt), Mt;
  },
  dragControlEnd: function(t, e) {
    var r = e.datas;
    if (!r.isScale)
      return !1;
    r.isScale = !1;
    var n = ve(t, e, {});
    return it(t, "onScaleEnd", n), n;
  },
  dragGroupControlCondition: rs,
  dragGroupControlStart: function(t, e) {
    var r = e.datas, n = this.dragControlStart(t, e);
    if (!n)
      return !1;
    var a = Ee(t, "resizable", e);
    r.moveableScale = t.scale;
    var i = Le(t, this, "dragControlStart", e, function(u, d) {
      return ta(t, u, r, d);
    }), o = function(u) {
      n.setFixedDirection(u), i.forEach(function(d, f) {
        d.setFixedDirection(u), ta(t, d.moveable, r, a[f]);
      });
    };
    r.setFixedDirection = o;
    var s = I(I({}, n), { targets: t.props.targets, events: i, setFixedDirection: o }), l = it(t, "onScaleGroupStart", s);
    return r.isScale = l !== !1, r.isScale ? s : !1;
  },
  dragGroupControl: function(t, e) {
    var r = e.datas;
    if (r.isScale) {
      xa(t, "onBeforeScale", function(d) {
        it(t, "onBeforeScaleGroup", Et(t, e, I(I({}, d), { targets: t.props.targets }), !0));
      });
      var n = this.dragControl(t, e);
      if (n) {
        var a = n.dist, i = r.moveableScale;
        t.scale = [
          a[0] * i[0],
          a[1] * i[1]
        ];
        var o = t.props.keepRatio, s = r.fixedPosition, l = Le(t, this, "dragControl", e, function(d, f) {
          var c = O(ee(mn(t.rotation / 180 * Math.PI, 3), [
            f.datas.originalX * a[0],
            f.datas.originalY * a[1],
            1
          ], 3), 2), v = c[0], g = c[1];
          return I(I({}, f), {
            parentDist: null,
            parentScale: a,
            parentKeepRatio: o,
            // recalculate child fixed position for parent group's dragging.
            dragClient: $t(s, [v, g])
          });
        }), u = I({ targets: t.props.targets, events: l }, n);
        return it(t, "onScaleGroup", u), u;
      }
    }
  },
  dragGroupControlEnd: function(t, e) {
    var r = e.isDrag, n = e.datas;
    if (n.isScale) {
      this.dragControlEnd(t, e);
      var a = Le(t, this, "dragControlEnd", e), i = ve(t, e, {
        targets: t.props.targets,
        events: a
      });
      return it(t, "onScaleGroupEnd", i), r;
    }
  },
  /**
       * @method Moveable.Scalable#request
       * @param {Moveable.Scalable.ScalableRequestParam} e - the Scalable's request parameter
       * @return {Moveable.Requester} Moveable Requester
       * @example
  
       * // Instantly Request (requestStart - request - requestEnd)
       * moveable.request("scalable", { deltaWidth: 10, deltaHeight: 10 }, true);
       *
       * // requestStart
       * const requester = moveable.request("scalable");
       *
       * // request
       * requester.request({ deltaWidth: 10, deltaHeight: 10 });
       * requester.request({ deltaWidth: 10, deltaHeight: 10 });
       * requester.request({ deltaWidth: 10, deltaHeight: 10 });
       *
       * // requestEnd
       * requester.requestEnd();
       */
  request: function() {
    var t = {}, e = 0, r = 0, n = !1;
    return {
      isControl: !0,
      requestStart: function(a) {
        return n = a.useSnap, {
          datas: t,
          parentDirection: a.direction || [1, 1],
          useSnap: n
        };
      },
      request: function(a) {
        return e += a.deltaWidth, r += a.deltaHeight, {
          datas: t,
          parentDist: [e, r],
          parentKeepRatio: a.keepRatio,
          useSnap: n
        };
      },
      requestEnd: function() {
        return { datas: t, isDrag: !0, useSnap: n };
      }
    };
  }
};
function Xe(t, e) {
  return t.map(function(r, n) {
    return Un(r, e[n], 1, 2);
  });
}
function ns(t, e, r) {
  var n = Vt(t, e), a = Vt(t, r), i = a - n;
  return i >= 0 ? i : i + 2 * Math.PI;
}
function Vv(t, e) {
  var r = ns(t[0], t[1], t[2]), n = ns(e[0], e[1], e[2]), a = Math.PI;
  return !(r >= a && n <= a || r <= a && n >= a);
}
var Wv = {
  name: "warpable",
  ableGroup: "size",
  props: [
    "warpable",
    "renderDirections",
    "edge",
    "displayAroundControls"
  ],
  events: [
    "warpStart",
    "warp",
    "warpEnd"
  ],
  viewClassName: Ui("warpable"),
  render: function(t, e) {
    var r = t.props, n = r.resizable, a = r.scalable, i = r.warpable, o = r.zoom;
    if (n || a || !i)
      return [];
    var s = t.state, l = s.pos1, u = s.pos2, d = s.pos3, f = s.pos4, c = Xe(l, u), v = Xe(u, l), g = Xe(l, d), h = Xe(d, l), m = Xe(d, f), b = Xe(f, d), x = Xe(u, f), C = Xe(f, u);
    return K([
      e.createElement("div", { className: pt("line"), key: "middeLine1", style: Zr(c, m, o) }),
      e.createElement("div", { className: pt("line"), key: "middeLine2", style: Zr(v, b, o) }),
      e.createElement("div", { className: pt("line"), key: "middeLine3", style: Zr(g, x, o) }),
      e.createElement("div", { className: pt("line"), key: "middeLine4", style: Zr(h, C, o) })
    ], O($l(t, "warpable", e)), !1);
  },
  dragControlCondition: function(t, e) {
    if (e.isRequest)
      return !1;
    var r = e.inputEvent.target;
    return Ut(r, pt("direction")) && Ut(r, pt("warpable"));
  },
  dragControlStart: function(t, e) {
    var r = e.datas, n = e.inputEvent, a = t.props.target, i = n.target, o = nu(i, r);
    if (!o || !a)
      return !1;
    var s = t.state, l = s.transformOrigin, u = s.is3d, d = s.targetTransform, f = s.targetMatrix, c = s.width, v = s.height, g = s.left, h = s.top;
    r.datas = {}, r.targetTransform = d, r.warpTargetMatrix = u ? f : Me(f, 3, 4), r.targetInverseMatrix = il(Oe(r.warpTargetMatrix, 4), 3, 4), r.direction = o, r.left = g, r.top = h, r.poses = [
      [0, 0],
      [c, 0],
      [0, v],
      [c, v]
    ].map(function(x) {
      return gt(x, l);
    }), r.nextPoses = r.poses.map(function(x) {
      var C = O(x, 2), w = C[0], M = C[1];
      return ee(r.warpTargetMatrix, [w, M, 0, 1], 4);
    }), r.startValue = _t(4), r.prevMatrix = _t(4), r.absolutePoses = be(s), r.posIndexes = Sl(o), pr(t, e), ga(t, e, "matrix3d"), s.snapRenderInfo = {
      request: e.isRequest,
      direction: o
    };
    var m = Et(t, e, I({ set: function(x) {
      r.startValue = x;
    } }, pa(t, e))), b = it(t, "onWarpStart", m);
    return b !== !1 && (r.isWarp = !0), r.isWarp;
  },
  dragControl: function(t, e) {
    var r = e.datas, n = e.isRequest, a = e.distX, i = e.distY, o = r.targetInverseMatrix, s = r.prevMatrix, l = r.isWarp, u = r.startValue, d = r.poses, f = r.posIndexes, c = r.absolutePoses;
    if (!l)
      return !1;
    if (fa(t, e, "matrix3d"), Lr(t, "warpable")) {
      var v = f.map(function(R) {
        return c[R];
      });
      v.length > 1 && v.push([
        (v[0][0] + v[1][0]) / 2,
        (v[0][1] + v[1][1]) / 2
      ]);
      var g = ya(t, n, {
        horizontal: v.map(function(R) {
          return R[1] + i;
        }),
        vertical: v.map(function(R) {
          return R[0] + a;
        })
      }), h = g.horizontal, m = g.vertical;
      i -= h.offset, a -= m.offset;
    }
    var b = Ae({ datas: r, distX: a, distY: i }, !0), x = r.nextPoses.slice();
    if (f.forEach(function(R) {
      x[R] = $t(x[R], b);
    }), !uf.every(function(R) {
      return Vv(R.map(function($) {
        return d[$];
      }), R.map(function($) {
        return x[$];
      }));
    }))
      return !1;
    var C = Oi(d[0], d[2], d[1], d[3], x[0], x[2], x[1], x[3]);
    if (!C.length)
      return !1;
    var w = At(o, C, 4), M = Cl(r, w, !0), S = At(Oe(s, 4), M, 4);
    r.prevMatrix = M;
    var E = At(u, M, 4), T = va(r, "matrix3d(".concat(E.join(", "), ")"), "matrix3d(".concat(M.join(", "), ")"));
    return Gi(e, T), it(t, "onWarp", Et(t, e, I({ delta: S, matrix: E, dist: M, multiply: At, transform: T }, ie({
      transform: T
    }, e)))), !0;
  },
  dragControlEnd: function(t, e) {
    var r = e.datas, n = e.isDrag;
    return r.isWarp ? (r.isWarp = !1, it(t, "onWarpEnd", ve(t, e, {})), n) : !1;
  }
}, Yv = /* @__PURE__ */ pt("area-pieces"), Ln = /* @__PURE__ */ pt("area-piece"), cu = /* @__PURE__ */ pt("avoid"), Xv = pt("view-dragging");
function ja(t) {
  var e = t.areaElement;
  if (e) {
    var r = t.state, n = r.width, a = r.height;
    Gs(e, cu), e.style.cssText += "left: 0px; top: 0px; width: ".concat(n, "px; height: ").concat(a, "px");
  }
}
function as(t) {
  return t.createElement(
    "div",
    { key: "area_pieces", className: Yv },
    t.createElement("div", { className: Ln }),
    t.createElement("div", { className: Ln }),
    t.createElement("div", { className: Ln }),
    t.createElement("div", { className: Ln })
  );
}
var fu = {
  name: "dragArea",
  props: [
    "dragArea",
    "passDragArea"
  ],
  events: [
    "click",
    "clickGroup"
  ],
  render: function(t, e) {
    var r = t.props, n = r.target, a = r.dragArea, i = r.groupable, o = r.passDragArea, s = t.getState(), l = s.width, u = s.height, d = s.renderPoses, f = o ? pt("area", "pass") : pt("area");
    if (i)
      return [
        e.createElement("div", { key: "area", ref: Ge(t, "areaElement"), className: f }),
        as(e)
      ];
    if (!n || !a)
      return [];
    var c = Oi([0, 0], [l, 0], [0, u], [l, u], d[0], d[1], d[2], d[3]), v = c.length ? ba(c, !0) : "none";
    return [
      e.createElement("div", { key: "area", ref: Ge(t, "areaElement"), className: f, style: {
        top: "0px",
        left: "0px",
        width: "".concat(l, "px"),
        height: "".concat(u, "px"),
        transformOrigin: "0 0",
        transform: v
      } }),
      as(e)
    ];
  },
  dragStart: function(t, e) {
    var r = e.datas, n = e.clientX, a = e.clientY, i = e.inputEvent;
    if (!i)
      return !1;
    r.isDragArea = !1;
    var o = t.areaElement, s = t.state, l = s.moveableClientRect, u = s.renderPoses, d = s.rootMatrix, f = s.is3d, c = l.left, v = l.top, g = me(u), h = g.left, m = g.top, b = g.width, x = g.height, C = f ? 4 : 3, w = O(Ar(d, [n - c, a - v], C), 2), M = w[0], S = w[1];
    M -= h, S -= m;
    var E = [
      { left: h, top: m, width: b, height: S - 10 },
      { left: h, top: m, width: M - 10, height: x },
      { left: h, top: m + S + 10, width: b, height: x - S - 10 },
      { left: h + M + 10, top: m, width: b - M - 10, height: x }
    ], T = [].slice.call(o.nextElementSibling.children);
    E.forEach(function(R, $) {
      T[$].style.cssText = "left: ".concat(R.left, "px;top: ").concat(R.top, "px; width: ").concat(R.width, "px; height: ").concat(R.height, "px;");
    }), zs(o, cu), s.disableNativeEvent = !0;
  },
  drag: function(t, e) {
    var r = e.datas, n = e.inputEvent;
    if (this.enableNativeEvent(t), !n)
      return !1;
    r.isDragArea || (r.isDragArea = !0, ja(t));
  },
  dragEnd: function(t, e) {
    this.enableNativeEvent(t);
    var r = e.inputEvent, n = e.datas;
    if (!r)
      return !1;
    n.isDragArea || ja(t);
  },
  dragGroupStart: function(t, e) {
    return this.dragStart(t, e);
  },
  dragGroup: function(t, e) {
    return this.drag(t, e);
  },
  dragGroupEnd: function(t, e) {
    return this.dragEnd(t, e);
  },
  unset: function(t) {
    ja(t), t.state.disableNativeEvent = !1;
  },
  enableNativeEvent: function(t) {
    var e = t.state;
    e.disableNativeEvent && Os(function() {
      e.disableNativeEvent = !1;
    });
  }
}, jv = bn("origin", {
  props: ["origin", "svgOrigin"],
  render: function(t, e) {
    var r = t.props, n = r.zoom, a = r.svgOrigin, i = r.groupable, o = t.getState(), s = o.beforeOrigin, l = o.rotation, u = o.svg, d = o.allMatrix, f = o.is3d, c = o.left, v = o.top, g = o.offsetWidth, h = o.offsetHeight, m;
    if (!i && u && a) {
      var b = O(Ji(a, g, h), 2), x = b[0], C = b[1], w = f ? 4 : 3, M = Nt(d, [x, C], w);
      m = aa(l, n, gt(M, [c, v]));
    } else
      m = aa(l, n, s);
    return [
      e.createElement("div", { className: pt("control", "origin"), style: m, key: "beforeOrigin" })
    ];
  }
});
function qv(t) {
  var e = t.scrollContainer;
  return [
    e.scrollLeft,
    e.scrollTop
  ];
}
var Uv = {
  name: "scrollable",
  canPinch: !0,
  props: [
    "scrollable",
    "scrollContainer",
    "scrollThreshold",
    "scrollThrottleTime",
    "getScrollPosition",
    "scrollOptions"
  ],
  events: [
    "scroll",
    "scrollGroup"
  ],
  dragRelation: "strong",
  dragStart: function(t, e) {
    var r = t.props, n = r.scrollContainer, a = n === void 0 ? t.getContainer() : n, i = r.scrollOptions, o = new Mc(), s = Ie(a, !0);
    e.datas.dragScroll = o, t.state.dragScroll = o;
    var l = e.isControl ? "controlGesto" : "targetGesto", u = e.targets;
    o.on("scroll", function(d) {
      var f = d.container, c = d.direction, v = Et(t, e, {
        scrollContainer: f,
        direction: c
      }), g = u ? "onScrollGroup" : "onScroll";
      u && (v.targets = u), it(t, g, v);
    }).on("move", function(d) {
      var f = d.offsetX, c = d.offsetY, v = d.inputEvent;
      t[l].scrollBy(f, c, v.inputEvent, !1);
    }).on("scrollDrag", function(d) {
      var f = d.next;
      f(t[l].getCurrentEvent());
    }), o.dragStart(e, I({ container: s }, i));
  },
  checkScroll: function(t, e) {
    var r = e.datas.dragScroll;
    if (r) {
      var n = t.props, a = n.scrollContainer, i = a === void 0 ? t.getContainer() : a, o = n.scrollThreshold, s = o === void 0 ? 0 : o, l = n.scrollThrottleTime, u = l === void 0 ? 0 : l, d = n.getScrollPosition, f = d === void 0 ? qv : d, c = n.scrollOptions;
      return r.drag(e, I({ container: i, threshold: s, throttleTime: u, getScrollPosition: function(v) {
        return f({ scrollContainer: v.container, direction: v.direction });
      } }, c)), !0;
    }
  },
  drag: function(t, e) {
    return this.checkScroll(t, e);
  },
  dragEnd: function(t, e) {
    e.datas.dragScroll.dragEnd(), e.datas.dragScroll = null;
  },
  dragControlStart: function(t, e) {
    return this.dragStart(t, I(I({}, e), { isControl: !0 }));
  },
  dragControl: function(t, e) {
    return this.drag(t, e);
  },
  dragControlEnd: function(t, e) {
    return this.dragEnd(t, e);
  },
  dragGroupStart: function(t, e) {
    return this.dragStart(t, I(I({}, e), { targets: t.props.targets }));
  },
  dragGroup: function(t, e) {
    return this.drag(t, I(I({}, e), { targets: t.props.targets }));
  },
  dragGroupEnd: function(t, e) {
    return this.dragEnd(t, I(I({}, e), { targets: t.props.targets }));
  },
  dragGroupControlStart: function(t, e) {
    return this.dragStart(t, I(I({}, e), { targets: t.props.targets, isControl: !0 }));
  },
  dragGroupControl: function(t, e) {
    return this.drag(t, I(I({}, e), { targets: t.props.targets }));
  },
  dragGroupControEnd: function(t, e) {
    return this.dragEnd(t, I(I({}, e), { targets: t.props.targets }));
  },
  unset: function(t) {
    var e, r = t.state;
    (e = r.dragScroll) === null || e === void 0 || e.dragEnd(), r.dragScroll = null;
  }
}, vu = {
  name: "",
  props: [
    "target",
    "dragTargetSelf",
    "dragTarget",
    "dragContainer",
    "container",
    "warpSelf",
    "rootContainer",
    "useResizeObserver",
    "useMutationObserver",
    "zoom",
    "dragFocusedInput",
    "transformOrigin",
    "ables",
    "className",
    "pinchThreshold",
    "pinchOutside",
    "triggerAblesSimultaneously",
    "checkInput",
    "cspNonce",
    "translateZ",
    "hideDefaultLines",
    "props",
    "flushSync",
    "stopPropagation",
    "preventClickEventOnDrag",
    "preventClickDefault",
    "viewContainer",
    "persistData",
    "useAccuratePosition",
    "firstRenderState",
    "linePadding",
    "controlPadding",
    "preventDefault",
    "preventRightClick",
    "preventWheelClick",
    "requestStyles"
  ],
  events: [
    "changeTargets"
  ]
}, Kv = bn("padding", {
  props: ["padding"],
  render: function(t, e) {
    var r = t.props;
    if (r.dragArea)
      return [];
    var n = du(r.padding || {}), a = n.left, i = n.top, o = n.right, s = n.bottom, l = t.getState(), u = l.renderPoses, d = l.pos1, f = l.pos2, c = l.pos3, v = l.pos4, g = [d, f, c, v], h = [];
    return a > 0 && h.push([0, 2]), i > 0 && h.push([0, 1]), o > 0 && h.push([1, 3]), s > 0 && h.push([2, 3]), h.map(function(m, b) {
      var x = O(m, 2), C = x[0], w = x[1], M = g[C], S = g[w], E = u[C], T = u[w], R = Oi([0, 0], [100, 0], [0, 100], [100, 100], M, S, E, T);
      if (R.length)
        return e.createElement("div", { key: "padding".concat(b), className: pt("padding"), style: {
          transform: ba(R, !0)
        } });
    });
  }
}), is = ["nw", "ne", "se", "sw"];
function Fn(t, e) {
  var r = t[0] + t[1], n = r > e ? e / r : 1;
  return t[0] *= n, t[1] = e - t[1] * n, t;
}
var Zv = [1, 2, 5, 6], Jv = [0, 3, 4, 7], sr = [1, -1, -1, 1], lr = [1, 1, -1, -1];
function Qi(t, e, r, n, a, i, o, s) {
  a === void 0 && (a = 0), i === void 0 && (i = 0), o === void 0 && (o = r), s === void 0 && (s = n);
  var l = [], u = !1, d = t.filter(function(c) {
    return !c.virtual;
  }), f = d.map(function(c) {
    var v = c.horizontal, g = c.vertical, h = c.pos;
    if (g && !u && (u = !0, l.push("/")), u) {
      var m = Math.max(0, g === 1 ? h[1] - i : s - h[1]);
      return l.push(we(m, n, e)), m;
    } else {
      var m = Math.max(0, v === 1 ? h[0] - a : o - h[0]);
      return l.push(we(m, r, e)), m;
    }
  });
  return {
    radiusPoses: d,
    styles: l,
    raws: f
  };
}
function pu(t) {
  for (var e = [0, 0], r = [0, 0], n = t.length, a = 0; a < n; ++a) {
    var i = t[a];
    i.sub && (i.horizontal && (e[1] === 0 && (e[0] = a), e[1] = a - e[0] + 1, r[0] = a + 1), i.vertical && (r[1] === 0 && (r[0] = a), r[1] = a - r[0] + 1));
  }
  return {
    horizontalRange: e,
    verticalRange: r
  };
}
function gu(t, e, r, n, a, i, o) {
  var s, l, u, d;
  i === void 0 && (i = [0, 0]), o === void 0 && (o = !1);
  var f = t.indexOf("/"), c = (f > -1 ? t.slice(0, f) : t).length, v = t.slice(0, c), g = t.slice(c + 1), h = v.length, m = g.length, b = m > 0, x = O(v, 4), C = x[0], w = C === void 0 ? "0px" : C, M = x[1], S = M === void 0 ? w : M, E = x[2], T = E === void 0 ? w : E, R = x[3], $ = R === void 0 ? S : R, _ = O(g, 4), B = _[0], A = B === void 0 ? w : B, G = _[1], N = G === void 0 ? b ? A : S : G, W = _[2], X = W === void 0 ? b ? A : T : W, V = _[3], j = V === void 0 ? b ? N : $ : V, U = [w, S, T, $].map(function(tt) {
    return Ot(tt, e);
  }), F = [A, N, X, j].map(function(tt) {
    return Ot(tt, r);
  }), rt = U.slice(), et = F.slice();
  s = O(Fn([rt[0], rt[1]], e), 2), rt[0] = s[0], rt[1] = s[1], l = O(Fn([rt[3], rt[2]], e), 2), rt[3] = l[0], rt[2] = l[1], u = O(Fn([et[0], et[3]], r), 2), et[0] = u[0], et[3] = u[1], d = O(Fn([et[1], et[2]], r), 2), et[1] = d[0], et[2] = d[1];
  var J = o ? rt : rt.slice(0, Math.max(i[0], h)), nt = o ? et : et.slice(0, Math.max(i[1], m));
  return K(K([], O(J.map(function(tt, Z) {
    var vt = is[Z];
    return {
      virtual: Z >= h,
      horizontal: sr[Z],
      vertical: 0,
      pos: [n + tt, a + (lr[Z] === -1 ? r : 0)],
      sub: !0,
      raw: U[Z],
      direction: vt
    };
  })), !1), O(nt.map(function(tt, Z) {
    var vt = is[Z];
    return {
      virtual: Z >= m,
      horizontal: 0,
      vertical: lr[Z],
      pos: [n + (sr[Z] === -1 ? e : 0), a + tt],
      sub: !0,
      raw: F[Z],
      direction: vt
    };
  })), !1);
}
function Qv(t, e, r, n, a) {
  a === void 0 && (a = e.length);
  var i = pu(t.slice(n)), o = i.horizontalRange, s = i.verticalRange, l = r - n, u = 0;
  if (l === 0)
    u = a;
  else if (l > 0 && l < o[1])
    u = o[1] - l;
  else if (l >= s[0])
    u = s[0] + s[1] - l;
  else
    return;
  t.splice(r, u), e.splice(r, u);
}
function tp(t, e, r, n, a, i, o, s, l, u, d) {
  u === void 0 && (u = 0), d === void 0 && (d = 0);
  var f = pu(t.slice(r)), c = f.horizontalRange, v = f.verticalRange;
  if (n > -1)
    for (var g = sr[n] === 1 ? i - u : s - i, h = c[1]; h <= n; ++h) {
      var m = lr[h] === 1 ? d : l, b = 0;
      if (n === h ? b = i : h === 0 ? b = u + g : sr[h] === -1 && (b = s - (e[r][0] - u)), t.splice(r + h, 0, {
        horizontal: sr[h],
        vertical: 0,
        pos: [b, m]
      }), e.splice(r + h, 0, [b, m]), h === 0)
        break;
    }
  else if (a > -1) {
    var x = lr[a] === 1 ? o - d : l - o;
    if (c[1] === 0 && v[1] === 0) {
      var C = [
        u + x,
        d
      ];
      t.push({
        horizontal: sr[0],
        vertical: 0,
        pos: C
      }), e.push(C);
    }
    for (var w = v[0], h = v[1]; h <= a; ++h) {
      var b = sr[h] === 1 ? u : s, m = 0;
      if (a === h ? m = o : h === 0 ? m = d + x : lr[h] === 1 ? m = e[r + w][1] : lr[h] === -1 && (m = l - (e[r + w][1] - d)), t.push({
        horizontal: 0,
        vertical: lr[h],
        pos: [b, m]
      }), e.push([b, m]), h === 0)
        break;
    }
  }
}
function ep(t, e) {
  e === void 0 && (e = t.map(function(a) {
    return a.raw;
  }));
  var r = t.map(function(a, i) {
    return a.horizontal ? e[i] : null;
  }).filter(function(a) {
    return a != null;
  }), n = t.map(function(a, i) {
    return a.vertical ? e[i] : null;
  }).filter(function(a) {
    return a != null;
  });
  return {
    horizontals: r,
    verticals: n
  };
}
var rp = [
  [0, -1, "n"],
  [1, 0, "e"]
], np = [
  [-1, -1, "nw"],
  [0, -1, "n"],
  [1, -1, "ne"],
  [1, 0, "e"],
  [1, 1, "se"],
  [0, 1, "s"],
  [-1, 1, "sw"],
  [-1, 0, "w"]
];
function to(t, e, r) {
  var n = t.props.clipRelative, a = t.state, i = a.width, o = a.height, s = e, l = s.type, u = s.poses, d = l === "rect", f = l === "circle";
  if (l === "polygon")
    return r.map(function(S) {
      return "".concat(we(S[0], i, n), " ").concat(we(S[1], o, n));
    });
  if (d || l === "inset") {
    var c = r[1][1], v = r[3][0], g = r[7][0], h = r[5][1];
    if (d)
      return [
        c,
        v,
        h,
        g
      ].map(function(S) {
        return "".concat(S, "px");
      });
    var m = [c, i - v, o - h, g].map(function(S, E) {
      return we(S, E % 2 ? i : o, n);
    });
    if (r.length > 8) {
      var b = O(gt(r[4], r[0]), 2), x = b[0], C = b[1];
      m.push.apply(m, K(["round"], O(Qi(u.slice(8).map(function(S, E) {
        return I(I({}, S), { pos: r[E] });
      }), n, x, C, g, c, v, h).styles), !1));
    }
    return m;
  } else if (f || l === "ellipse") {
    var w = r[0], M = we(Y(r[1][1] - w[1]), f ? Math.sqrt((i * i + o * o) / 2) : o, n), m = f ? [M] : [we(Y(r[2][0] - w[0]), i, n), M];
    return m.push("at", we(w[0], i, n), we(w[1], o, n)), m;
  }
}
function oa(t, e, r, n) {
  var a = [n, (n + e) / 2, e], i = [t, (t + r) / 2, r];
  return np.map(function(o) {
    var s = O(o, 3), l = s[0], u = s[1], d = s[2], f = a[l + 1], c = i[u + 1];
    return {
      vertical: Y(u),
      horizontal: Y(l),
      direction: d,
      pos: [f, c]
    };
  });
}
function hu(t) {
  var e = [1 / 0, -1 / 0], r = [1 / 0, -1 / 0];
  return t.forEach(function(n) {
    var a = n.pos;
    e[0] = Math.min(e[0], a[0]), e[1] = Math.max(e[1], a[0]), r[0] = Math.min(r[0], a[1]), r[1] = Math.max(r[1], a[1]);
  }), [
    Y(e[1] - e[0]),
    Y(r[1] - r[0])
  ];
}
function os(t, e, r, n, a) {
  var i, o, s, l, u, d, f, c, v;
  if (t) {
    var g = a;
    if (!g) {
      var h = ce(t), m = h("clipPath");
      g = m !== "none" ? m : h("clip");
    }
    if (!((!g || g === "none" || g === "auto") && (g = n, !g))) {
      var b = Is(g), x = b.prefix, C = x === void 0 ? g : x, w = b.value, M = w === void 0 ? "" : w, S = C === "circle", E = " ";
      if (C === "polygon") {
        var T = ur(M || "0% 0%, 100% 0%, 100% 100%, 0% 100%");
        E = ",";
        var R = T.map(function(Bt) {
          var Jt = O(Bt.split(" "), 2), jt = Jt[0], Lt = Jt[1];
          return {
            vertical: 1,
            horizontal: 1,
            pos: [
              Ot(jt, e),
              Ot(Lt, r)
            ]
          };
        }), $ = fr(R.map(function(Bt) {
          return Bt.pos;
        }));
        return {
          type: C,
          clipText: g,
          poses: R,
          splitter: E,
          left: $.minX,
          right: $.maxX,
          top: $.minY,
          bottom: $.maxY
        };
      } else if (S || C === "ellipse") {
        var _ = "", B = "", A = 0, G = 0, T = Ke(M);
        if (S) {
          var N = "";
          i = O(T, 4), o = i[0], N = o === void 0 ? "50%" : o, s = i[2], _ = s === void 0 ? "50%" : s, l = i[3], B = l === void 0 ? "50%" : l, A = Ot(N, Math.sqrt((e * e + r * r) / 2)), G = A;
        } else {
          var W = "", X = "";
          u = O(T, 5), d = u[0], W = d === void 0 ? "50%" : d, f = u[1], X = f === void 0 ? "50%" : f, c = u[3], _ = c === void 0 ? "50%" : c, v = u[4], B = v === void 0 ? "50%" : v, A = Ot(W, e), G = Ot(X, r);
        }
        var V = [
          Ot(_, e),
          Ot(B, r)
        ], R = K([
          {
            vertical: 1,
            horizontal: 1,
            pos: V,
            direction: "nesw"
          }
        ], O(rp.slice(0, S ? 1 : 2).map(function(jt) {
          return {
            vertical: Y(jt[1]),
            horizontal: jt[0],
            direction: jt[2],
            sub: !0,
            pos: [
              V[0] + jt[0] * A,
              V[1] + jt[1] * G
            ]
          };
        })), !1);
        return {
          type: C,
          clipText: g,
          radiusX: A,
          radiusY: G,
          left: V[0] - A,
          top: V[1] - G,
          right: V[0] + A,
          bottom: V[1] + G,
          poses: R,
          splitter: E
        };
      } else if (C === "inset") {
        var T = Ke(M || "0 0 0 0"), j = T.indexOf("round"), U = (j > -1 ? T.slice(0, j) : T).length, F = T.slice(U + 1), rt = O(T.slice(0, U), 4), et = rt[0], J = rt[1], nt = J === void 0 ? et : J, tt = rt[2], Z = tt === void 0 ? et : tt, vt = rt[3], xt = vt === void 0 ? nt : vt, Mt = O([et, Z].map(function(jt) {
          return Ot(jt, r);
        }), 2), Q = Mt[0], ut = Mt[1], Tt = O([xt, nt].map(function(jt) {
          return Ot(jt, e);
        }), 2), yt = Tt[0], ct = Tt[1], wt = e - ct, L = r - ut, Dt = gu(F, wt - yt, L - Q, yt, Q), R = K(K([], O(oa(Q, wt, L, yt)), !1), O(Dt), !1);
        return {
          type: "inset",
          clipText: g,
          poses: R,
          top: Q,
          left: yt,
          right: wt,
          bottom: L,
          radius: F,
          splitter: E
        };
      } else if (C === "rect") {
        var T = ur(M || "0px, ".concat(e, "px, ").concat(r, "px, 0px"));
        E = ",";
        var mt = O(T.map(function(fe) {
          var Zt = fn(fe).value;
          return Zt;
        }), 4), Pt = mt[0], ct = mt[1], ut = mt[2], yt = mt[3], R = oa(Pt, ct, ut, yt);
        return {
          type: "rect",
          clipText: g,
          poses: R,
          top: Pt,
          right: ct,
          bottom: ut,
          left: yt,
          values: T,
          splitter: E
        };
      }
    }
  }
}
function ap(t, e, r, n, a) {
  var i = t[e], o = i.direction, s = i.sub, l = t.map(function() {
    return [0, 0];
  }), u = o ? o.split("") : [];
  if (n && e < 8) {
    var d = u.filter(function(A) {
      return A === "w" || A === "e";
    }), f = u.filter(function(A) {
      return A === "n" || A === "s";
    }), c = d[0], v = f[0];
    l[e] = r;
    var g = O(hu(t), 2), h = g[0], m = g[1], b = h && m ? h / m : 0;
    if (b && a) {
      var x = (e + 4) % 8, C = t[x].pos, w = [0, 0];
      o.indexOf("w") > -1 ? w[0] = -1 : o.indexOf("e") > -1 && (w[0] = 1), o.indexOf("n") > -1 ? w[1] = -1 : o.indexOf("s") > -1 && (w[1] = 1);
      var M = su([h, m], r, b, w, !0), S = h + M[0], E = m + M[1], T = C[1], R = C[1], $ = C[0], _ = C[0];
      w[0] === -1 ? $ = _ - S : w[0] === 1 ? _ = $ + S : ($ = $ - S / 2, _ = _ + S / 2), w[1] === -1 ? T = R - E : (w[1] === 1 || (T = R - E / 2), R = T + E);
      var B = oa(T, _, R, $);
      t.forEach(function(A, G) {
        l[G][0] = B[G].pos[0] - A.pos[0], l[G][1] = B[G].pos[1] - A.pos[1];
      });
    } else
      t.forEach(function(A, G) {
        var N = A.direction;
        N && (N.indexOf(c) > -1 && (l[G][0] = r[0]), N.indexOf(v) > -1 && (l[G][1] = r[1]));
      }), c && (l[1][0] = r[0] / 2, l[5][0] = r[0] / 2), v && (l[3][1] = r[1] / 2, l[7][1] = r[1] / 2);
  } else o && !s ? u.forEach(function(A) {
    var G = A === "n" || A === "s";
    t.forEach(function(N, W) {
      var X = N.direction, V = N.horizontal, j = N.vertical;
      !X || X.indexOf(A) === -1 || (l[W] = [
        G || !V ? 0 : r[0],
        !G || !j ? 0 : r[1]
      ]);
    });
  }) : l[e] = r;
  return l;
}
function ip(t, e) {
  var r = O(xl(t, e), 2), n = r[0], a = r[1], i = e.datas, o = i.clipPath, s = i.clipIndex, l = o, u = l.type, d = l.poses, f = l.splitter, c = d.map(function(x) {
    return x.pos;
  });
  if (u === "polygon")
    c.splice(s, 0, [n, a]);
  else if (u === "inset") {
    var v = Zv.indexOf(s), g = Jv.indexOf(s), h = d.length;
    if (tp(d, c, 8, v, g, n, a, c[4][0], c[4][1], c[0][0], c[0][1]), h === d.length)
      return;
  } else
    return;
  var m = to(t, o, c), b = "".concat(u, "(").concat(m.join(f), ")");
  it(t, "onClip", Et(t, e, I({ clipEventType: "added", clipType: u, poses: c, clipStyles: m, clipStyle: b, distX: 0, distY: 0 }, ie({
    clipPath: b
  }, e))));
}
function op(t, e) {
  var r = e.datas, n = r.clipPath, a = r.clipIndex, i = n, o = i.type, s = i.poses, l = i.splitter, u = s.map(function(v) {
    return v.pos;
  }), d = u.length;
  if (o === "polygon")
    s.splice(a, 1), u.splice(a, 1);
  else if (o === "inset") {
    if (a < 8 || (Qv(s, u, a, 8, d), d === s.length))
      return;
  } else
    return;
  var f = to(t, n, u), c = "".concat(o, "(").concat(f.join(l), ")");
  it(t, "onClip", Et(t, e, I({ clipEventType: "removed", clipType: o, poses: u, clipStyles: f, clipStyle: c, distX: 0, distY: 0 }, ie({
    clipPath: c
  }, e))));
}
var sp = {
  name: "clippable",
  props: [
    "clippable",
    "defaultClipPath",
    "customClipPath",
    "keepRatio",
    "clipRelative",
    "clipArea",
    "dragWithClip",
    "clipTargetBounds",
    "clipVerticalGuidelines",
    "clipHorizontalGuidelines",
    "clipSnapThreshold"
  ],
  events: [
    "clipStart",
    "clip",
    "clipEnd"
  ],
  css: [
    `.control.clip-control {
background: #6d6;
cursor: pointer;
}
.control.clip-control.clip-radius {
background: #d66;
}
.line.clip-line {
background: #6e6;
cursor: move;
z-index: 1;
}
.clip-area {
position: absolute;
top: 0;
left: 0;
}
.clip-ellipse {
position: absolute;
cursor: move;
border: 1px solid #6d6;
border: var(--zoompx) solid #6d6;
border-radius: 50%;
transform-origin: 0px 0px;
}`,
    `:host {
--bounds-color: #d66;
}`,
    `.guideline {
pointer-events: none;
z-index: 2;
}`,
    `.line.guideline.bounds {
background: #d66;
background: var(--bounds-color);
}`
  ],
  render: function(t, e) {
    var r = t.props, n = r.customClipPath, a = r.defaultClipPath, i = r.clipArea, o = r.zoom, s = r.groupable, l = t.getState(), u = l.target, d = l.width, f = l.height, c = l.allMatrix, v = l.is3d, g = l.left, h = l.top, m = l.pos1, b = l.pos2, x = l.pos3, C = l.pos4, w = l.clipPathState, M = l.snapBoundInfos, S = l.rotation;
    if (!u || s)
      return [];
    var E = os(u, d, f, a || "inset", w || n);
    if (!E)
      return [];
    var T = v ? 4 : 3, R = E.type, $ = E.poses, _ = $.map(function(ct) {
      var wt = Nt(c, ct.pos, T);
      return [
        wt[0] - g,
        wt[1] - h
      ];
    }), B = [], A = [], G = R === "rect", N = R === "inset", W = R === "polygon";
    if (G || N || W) {
      var X = N ? _.slice(0, 8) : _;
      A = X.map(function(ct, wt) {
        var L = wt === 0 ? X[X.length - 1] : X[wt - 1], Dt = Vt(L, ct), mt = Jl(L, ct);
        return e.createElement("div", { key: "clipLine".concat(wt), className: pt("line", "clip-line", "snap-control"), "data-clip-index": wt, style: {
          width: "".concat(mt, "px"),
          transform: "translate(".concat(L[0], "px, ").concat(L[1], "px) rotate(").concat(Dt, "rad) scaleY(").concat(o, ")")
        } });
      });
    }
    if (B = _.map(function(ct, wt) {
      return e.createElement("div", { key: "clipControl".concat(wt), className: pt("control", "clip-control", "snap-control"), "data-clip-index": wt, style: {
        transform: "translate(".concat(ct[0], "px, ").concat(ct[1], "px) rotate(").concat(S, "rad) scale(").concat(o, ")")
      } });
    }), N && B.push.apply(B, K([], O(_.slice(8).map(function(ct, wt) {
      return e.createElement("div", { key: "clipRadiusControl".concat(wt), className: pt("control", "clip-control", "clip-radius", "snap-control"), "data-clip-index": 8 + wt, style: {
        transform: "translate(".concat(ct[0], "px, ").concat(ct[1], "px) rotate(").concat(S, "rad) scale(").concat(o, ")")
      } });
    })), !1)), R === "circle" || R === "ellipse") {
      var V = E.left, j = E.top, U = E.radiusX, F = E.radiusY, rt = O(gt(Nt(c, [V, j], T), Nt(c, [0, 0], T)), 2), et = rt[0], J = rt[1], nt = "none";
      if (!i) {
        for (var tt = Math.max(10, U / 5, F / 5), Z = [], vt = 0; vt <= tt; ++vt) {
          var xt = Math.PI * 2 / tt * vt;
          Z.push([
            U + (U - o) * Math.cos(xt),
            F + (F - o) * Math.sin(xt)
          ]);
        }
        Z.push([U, -2]), Z.push([-2, -2]), Z.push([-2, F * 2 + 2]), Z.push([U * 2 + 2, F * 2 + 2]), Z.push([U * 2 + 2, -2]), Z.push([U, -2]), nt = "polygon(".concat(Z.map(function(ct) {
          return "".concat(ct[0], "px ").concat(ct[1], "px");
        }).join(", "), ")");
      }
      B.push(e.createElement("div", { key: "clipEllipse", className: pt("clip-ellipse", "snap-control"), style: {
        width: "".concat(U * 2, "px"),
        height: "".concat(F * 2, "px"),
        clipPath: nt,
        transform: "translate(".concat(-g + et, "px, ").concat(-h + J, "px) ").concat(ba(c))
      } }));
    }
    if (i) {
      var Mt = me(K([m, b, x, C], O(_), !1)), Q = Mt.width, ut = Mt.height, Tt = Mt.left, yt = Mt.top;
      if (W || G || N) {
        var Z = N ? _.slice(0, 8) : _;
        B.push(e.createElement("div", { key: "clipArea", className: pt("clip-area", "snap-control"), style: {
          width: "".concat(Q, "px"),
          height: "".concat(ut, "px"),
          transform: "translate(".concat(Tt, "px, ").concat(yt, "px)"),
          clipPath: "polygon(".concat(Z.map(function(wt) {
            return "".concat(wt[0] - Tt, "px ").concat(wt[1] - yt, "px");
          }).join(", "), ")")
        } }));
      }
    }
    return M && ["vertical", "horizontal"].forEach(function(ct) {
      var wt = M[ct], L = ct === "horizontal";
      wt.isSnap && A.push.apply(A, K([], O(wt.snap.posInfos.map(function(Dt, mt) {
        var Pt = Dt.pos, Bt = gt(Nt(c, L ? [0, Pt] : [Pt, 0], T), [g, h]), Jt = gt(Nt(c, L ? [d, Pt] : [Pt, f], T), [g, h]);
        return un(e, "", Bt, Jt, o, "clip".concat(ct, "snap").concat(mt), "guideline");
      })), !1)), wt.isBound && A.push.apply(A, K([], O(wt.bounds.map(function(Dt, mt) {
        var Pt = Dt.pos, Bt = gt(Nt(c, L ? [0, Pt] : [Pt, 0], T), [g, h]), Jt = gt(Nt(c, L ? [d, Pt] : [Pt, f], T), [g, h]);
        return un(e, "", Bt, Jt, o, "clip".concat(ct, "bounds").concat(mt), "guideline", "bounds", "bold");
      })), !1));
    }), K(K([], O(B), !1), O(A), !1);
  },
  dragControlCondition: function(t, e) {
    return e.inputEvent && (e.inputEvent.target.getAttribute("class") || "").indexOf("clip") > -1;
  },
  dragStart: function(t, e) {
    var r = t.props, n = r.dragWithClip, a = n === void 0 ? !0 : n;
    return a ? !1 : this.dragControlStart(t, e);
  },
  drag: function(t, e) {
    return this.dragControl(t, I(I({}, e), { isDragTarget: !0 }));
  },
  dragEnd: function(t, e) {
    return this.dragControlEnd(t, e);
  },
  dragControlStart: function(t, e) {
    var r = t.state, n = t.props, a = n.defaultClipPath, i = n.customClipPath, o = r.target, s = r.width, l = r.height, u = e.inputEvent ? e.inputEvent.target : null, d = u && u.getAttribute("class") || "", f = e.datas, c = os(o, s, l, a || "inset", i);
    if (!c)
      return !1;
    var v = c.clipText, g = c.type, h = c.poses, m = it(t, "onClipStart", Et(t, e, {
      clipType: g,
      clipStyle: v,
      poses: h.map(function(b) {
        return b.pos;
      })
    }));
    return m === !1 ? (f.isClipStart = !1, !1) : (f.isControl = d && d.indexOf("clip-control") > -1, f.isLine = d.indexOf("clip-line") > -1, f.isArea = d.indexOf("clip-area") > -1 || d.indexOf("clip-ellipse") > -1, f.clipIndex = u ? parseInt(u.getAttribute("data-clip-index"), 10) : -1, f.clipPath = c, f.isClipStart = !0, r.clipPathState = v, pr(t, e), !0);
  },
  dragControl: function(t, e) {
    var r, n, a, i = e.datas, o = e.originalDatas, s = e.isDragTarget;
    if (!i.isClipStart)
      return !1;
    var l = i, u = l.isControl, d = l.isLine, f = l.isArea, c = l.clipIndex, v = l.clipPath;
    if (!v)
      return !1;
    var g = vr(t.props, "clippable"), h = g.keepRatio, m = 0, b = 0, x = o.draggable, C = Ae(e);
    s && x ? (r = O(x.prevBeforeDist, 2), m = r[0], b = r[1]) : (n = O(C, 2), m = n[0], b = n[1]);
    var w = [m, b], M = t.state, S = M.width, E = M.height, T = !f && !u && !d, R = v.type, $ = v.poses, _ = v.splitter, B = $.map(function(kt) {
      return kt.pos;
    });
    T && (m = -m, b = -b);
    var A = !u || $[c].direction === "nesw", G = R === "inset" || R === "rect", N = $.map(function() {
      return [0, 0];
    });
    if (u && !A) {
      var W = $[c], X = W.horizontal, V = W.vertical, j = [
        m * Y(X),
        b * Y(V)
      ];
      N = ap($, c, j, G, h);
    } else A && (N = B.map(function() {
      return [m, b];
    }));
    var U = B.map(function(kt, Rt) {
      return $t(kt, N[Rt]);
    }), F = K([], O(U), !1);
    M.snapBoundInfos = null;
    var rt = v.type === "circle", et = v.type === "ellipse";
    if (rt || et) {
      var J = me(U), nt = Y(J.bottom - J.top), tt = Y(et ? J.right - J.left : nt), Z = U[0][1] + nt, vt = U[0][0] - tt, xt = U[0][0] + tt;
      rt && (F.push([xt, J.bottom]), N.push([1, 0])), F.push([J.left, Z]), N.push([0, 1]), F.push([vt, J.bottom]), N.push([1, 0]);
    }
    var Mt = Xl((g.clipHorizontalGuidelines || []).map(function(kt) {
      return Ot("".concat(kt), E);
    }), (g.clipVerticalGuidelines || []).map(function(kt) {
      return Ot("".concat(kt), S);
    }), S, E), Q = [], ut = [];
    if (rt || et)
      Q = [F[4][0], F[2][0]], ut = [F[1][1], F[3][1]];
    else if (G) {
      var Tt = [F[0], F[2], F[4], F[6]], yt = [N[0], N[2], N[4], N[6]];
      Q = Tt.filter(function(kt, Rt) {
        return yt[Rt][0];
      }).map(function(kt) {
        return kt[0];
      }), ut = Tt.filter(function(kt, Rt) {
        return yt[Rt][1];
      }).map(function(kt) {
        return kt[1];
      });
    } else
      Q = F.filter(function(kt, Rt) {
        return N[Rt][0];
      }).map(function(kt) {
        return kt[0];
      }), ut = F.filter(function(kt, Rt) {
        return N[Rt][1];
      }).map(function(kt) {
        return kt[1];
      });
    var ct = [0, 0], wt = Wo(Mt, g.clipTargetBounds && { left: 0, top: 0, right: S, bottom: E }, Q, ut, 5, 5), L = wt.horizontal, Dt = wt.vertical, mt = L.offset, Pt = Dt.offset;
    if (L.isBound && (ct[1] += mt), Dt.isBound && (ct[0] += Pt), (et || rt) && N[0][0] === 0 && N[0][1] === 0) {
      var J = me(U), Bt = J.bottom - J.top, Jt = et ? J.right - J.left : Bt, jt = Dt.isBound ? Y(Pt) : Dt.snapIndex === 0 ? -Pt : Pt, Lt = L.isBound ? Y(mt) : L.snapIndex === 0 ? -mt : mt;
      Jt -= jt, Bt -= Lt, rt && (Bt = Gl(Dt, L) > 0 ? Bt : Jt, Jt = Bt);
      var Ht = F[0];
      F[1][1] = Ht[1] - Bt, F[2][0] = Ht[0] + Jt, F[3][1] = Ht[1] + Bt, F[4][0] = Ht[0] - Jt;
    } else if (G && h && u) {
      var fe = O(hu($), 2), Zt = fe[0], wn = fe[1], Fr = Zt && wn ? Zt / wn : 0, pe = $[c], hr = pe.direction || "", Hr = F[1][1], Z = F[5][1], vt = F[7][0], xt = F[3][0];
      Y(mt) <= Y(Pt) ? mt = ae(mt) * Y(Pt) / Fr : Pt = ae(Pt) * Y(mt) * Fr, hr.indexOf("w") > -1 ? vt -= Pt : hr.indexOf("e") > -1 ? xt -= Pt : (vt += Pt / 2, xt -= Pt / 2), hr.indexOf("n") > -1 ? Hr -= mt : hr.indexOf("s") > -1 ? Z -= mt : (Hr += mt / 2, Z -= mt / 2);
      var Sn = oa(Hr, xt, Z, vt);
      F.forEach(function(Pn, wa) {
        var Vr;
        Vr = O(Sn[wa].pos, 2), Pn[0] = Vr[0], Pn[1] = Vr[1];
      });
    } else
      F.forEach(function(kt, Rt) {
        var En = N[Rt];
        En[0] && (kt[0] -= Pt), En[1] && (kt[1] -= mt);
      });
    var ge = to(t, v, U), zt = "".concat(R, "(").concat(ge.join(_), ")");
    if (M.clipPathState = zt, rt || et)
      Q = [F[4][0], F[2][0]], ut = [F[1][1], F[3][1]];
    else if (G) {
      var Tt = [F[0], F[2], F[4], F[6]];
      Q = Tt.map(function(Rt) {
        return Rt[0];
      }), ut = Tt.map(function(Rt) {
        return Rt[1];
      });
    } else
      Q = F.map(function(kt) {
        return kt[0];
      }), ut = F.map(function(kt) {
        return kt[1];
      });
    if (M.snapBoundInfos = Wo(Mt, g.clipTargetBounds && { left: 0, top: 0, right: S, bottom: E }, Q, ut, 1, 1), x) {
      var We = M.is3d, Dn = M.allMatrix, Ca = We ? 4 : 3, er = ct;
      s && (er = [
        w[0] + ct[0] - C[0],
        w[1] + ct[1] - C[1]
      ]), x.deltaOffset = At(Dn, [er[0], er[1], 0, 0], Ca);
    }
    return it(t, "onClip", Et(t, e, I({ clipEventType: "changed", clipType: R, poses: U, clipStyle: zt, clipStyles: ge, distX: m, distY: b }, ie((a = {}, a[R === "rect" ? "clip" : "clipPath"] = zt, a), e)))), !0;
  },
  dragControlEnd: function(t, e) {
    this.unset(t);
    var r = e.isDrag, n = e.datas, a = e.isDouble, i = n.isLine, o = n.isClipStart, s = n.isControl;
    return o ? (it(t, "onClipEnd", ve(t, e, {})), a && (s ? op(t, e) : i && ip(t, e)), a || r) : !1;
  },
  unset: function(t) {
    t.state.clipPathState = "", t.state.snapBoundInfos = null;
  }
}, lp = {
  name: "originDraggable",
  props: [
    "originDraggable",
    "originRelative"
  ],
  events: [
    "dragOriginStart",
    "dragOrigin",
    "dragOriginEnd"
  ],
  css: [
    `:host[data-able-origindraggable] .control.origin {
pointer-events: auto;
}`
  ],
  dragControlCondition: function(t, e) {
    return e.isRequest ? e.requestAble === "originDraggable" : Ut(e.inputEvent.target, pt("origin"));
  },
  dragControlStart: function(t, e) {
    var r = e.datas;
    pr(t, e);
    var n = Et(t, e, {
      dragStart: ne.dragStart(t, new $r().dragStart([0, 0], e))
    }), a = it(t, "onDragOriginStart", n);
    return r.startOrigin = t.state.transformOrigin, r.startTargetOrigin = t.state.targetOrigin, r.prevOrigin = [0, 0], r.isDragOrigin = !0, a === !1 ? (r.isDragOrigin = !1, !1) : n;
  },
  dragControl: function(t, e) {
    var r = e.datas, n = e.isPinch, a = e.isRequest;
    if (!r.isDragOrigin)
      return !1;
    var i = O(Ae(e), 2), o = i[0], s = i[1], l = t.state, u = l.width, d = l.height, f = l.offsetMatrix, c = l.targetMatrix, v = l.is3d, g = t.props.originRelative, h = g === void 0 ? !0 : g, m = v ? 4 : 3, b = [o, s];
    if (a) {
      var x = e.distOrigin;
      (x[0] || x[1]) && (b = x);
    }
    var C = $t(r.startOrigin, b), w = $t(r.startTargetOrigin, b), M = gt(b, r.prevOrigin), S = Cn(f, c, C, m), E = t.getRect(), T = me(gr(S, u, d, m)), R = [
      E.left - T.left,
      E.top - T.top
    ];
    r.prevOrigin = b;
    var $ = [
      we(w[0], u, h),
      we(w[1], d, h)
    ].join(" "), _ = ne.drag(t, xn(e, t.state, R, !!n)), B = Et(t, e, I(I({ width: u, height: d, origin: C, dist: b, delta: M, transformOrigin: $, drag: _ }, ie({
      transformOrigin: $,
      transform: _.transform
    }, e)), { afterTransform: _.transform }));
    return it(t, "onDragOrigin", B), B;
  },
  dragControlEnd: function(t, e) {
    var r = e.datas;
    return r.isDragOrigin ? (it(t, "onDragOriginEnd", ve(t, e, {})), !0) : !1;
  },
  dragGroupControlCondition: function(t, e) {
    return this.dragControlCondition(t, e);
  },
  dragGroupControlStart: function(t, e) {
    var r = this.dragControlStart(t, e);
    return !!r;
  },
  dragGroupControl: function(t, e) {
    var r = this.dragControl(t, e);
    return r ? (t.transformOrigin = r.transformOrigin, !0) : !1;
  },
  /**
      * @method Moveable.OriginDraggable#request
      * @param {object} e - the OriginDraggable's request parameter
      * @param {number} [e.x] - x position
      * @param {number} [e.y] - y position
      * @param {number} [e.deltaX] - x number to move
      * @param {number} [e.deltaY] - y number to move
      * @param {array} [e.deltaOrigin] - left, top number to move transform-origin
      * @param {array} [e.origin] - transform-origin position
      * @param {number} [e.isInstant] - Whether to execute the request instantly
      * @return {Moveable.Requester} Moveable Requester
      * @example
  
      * // Instantly Request (requestStart - request - requestEnd)
      * // Use Relative Value
      * moveable.request("originDraggable", { deltaX: 10, deltaY: 10 }, true);
      * // Use Absolute Value
      * moveable.request("originDraggable", { x: 200, y: 100 }, true);
      * // Use Transform Value
      * moveable.request("originDraggable", { deltaOrigin: [10, 0] }, true);
      * moveable.request("originDraggable", { origin: [100, 0] }, true);
      * // requestStart
      * const requester = moveable.request("originDraggable");
      *
      * // request
      * // Use Relative Value
      * requester.request({ deltaX: 10, deltaY: 10 });
      * requester.request({ deltaX: 10, deltaY: 10 });
      * requester.request({ deltaX: 10, deltaY: 10 });
      * // Use Absolute Value
      * moveable.request("originDraggable", { x: 200, y: 100 });
      * moveable.request("originDraggable", { x: 220, y: 100 });
      * moveable.request("originDraggable", { x: 240, y: 100 });
      *
      * // requestEnd
      * requester.requestEnd();
      */
  request: function(t) {
    var e = {}, r = t.getRect(), n = 0, a = 0, i = r.transformOrigin, o = [0, 0];
    return {
      isControl: !0,
      requestStart: function() {
        return { datas: e };
      },
      request: function(s) {
        return "deltaOrigin" in s ? (o[0] += s.deltaOrigin[0], o[1] += s.deltaOrigin[1]) : "origin" in s ? (o[0] = s.origin[0] - i[0], o[1] = s.origin[1] - i[1]) : ("x" in s ? n = s.x - r.left : "deltaX" in s && (n += s.deltaX), "y" in s ? a = s.y - r.top : "deltaY" in s && (a += s.deltaY)), { datas: e, distX: n, distY: a, distOrigin: o };
      },
      requestEnd: function() {
        return { datas: e, isDrag: !0 };
      }
    };
  }
};
function up(t, e, r, n) {
  var a = t.filter(function(l) {
    var u = l.virtual, d = l.horizontal;
    return d && !u;
  }).length, i = t.filter(function(l) {
    var u = l.virtual, d = l.vertical;
    return d && !u;
  }).length, o = -1;
  if (e === 0 && (a === 0 ? o = 0 : a === 1 && (o = 1)), e === 2 && (a <= 2 ? o = 2 : a <= 3 && (o = 3)), e === 3 && (i === 0 ? o = 4 : i < 4 && (o = 7)), e === 1 && (i <= 1 ? o = 5 : i <= 2 && (o = 6)), !(o === -1 || !t[o].virtual)) {
    var s = t[o];
    dp(t, o), o < 4 ? s.pos[0] = r : s.pos[1] = n;
  }
}
function dp(t, e) {
  e < 4 ? t.slice(0, e + 1).forEach(function(r) {
    r.virtual = !1;
  }) : (t[0].virtual && (t[0].virtual = !1), t.slice(4, e + 1).forEach(function(r) {
    r.virtual = !1;
  }));
}
function cp(t, e) {
  e < 4 ? t.slice(e, 4).forEach(function(r) {
    r.virtual = !0;
  }) : t.slice(e).forEach(function(r) {
    r.virtual = !0;
  });
}
function ss(t, e, r, n, a) {
  n === void 0 && (n = [0, 0]);
  var i = [];
  return !t || t === "0px" ? i = [] : i = Ke(t), gu(i, e, r, 0, 0, n, a);
}
function ls(t, e, r, n, a) {
  var i = t.state, o = i.width, s = i.height, l = Qi(a, t.props.roundRelative, o, s), u = l.raws, d = l.styles, f = l.radiusPoses, c = ep(f, u), v = c.horizontals, g = c.verticals, h = d.join(" ");
  i.borderRadiusState = h;
  var m = Et(t, e, I({ horizontals: v, verticals: g, borderRadius: h, width: o, height: s, delta: n, dist: r }, ie({
    borderRadius: h
  }, e)));
  return it(t, "onRound", m), m;
}
function us(t) {
  var e, r, n = t.getState().style, a = n.borderRadius || "";
  if (!a && t.props.groupable) {
    var i = t.moveables[0], o = t.getTargets()[0];
    o && (i?.props.target === o ? (a = (r = (e = t.moveables[0]) === null || e === void 0 ? void 0 : e.state.style.borderRadius) !== null && r !== void 0 ? r : "", n.borderRadius = a) : (a = qi(o).borderRadius, n.borderRadius = a));
  }
  return a;
}
var fp = {
  name: "roundable",
  props: [
    "roundable",
    "roundRelative",
    "minRoundControls",
    "maxRoundControls",
    "roundClickable",
    "roundPadding",
    "isDisplayShadowRoundControls"
  ],
  events: [
    "roundStart",
    "round",
    "roundEnd",
    "roundGroupStart",
    "roundGroup",
    "roundGroupEnd"
  ],
  css: [
    `.control.border-radius {
background: #d66;
cursor: pointer;
z-index: 3;
}`,
    `.control.border-radius.vertical {
background: #d6d;
z-index: 2;
}`,
    `.control.border-radius.virtual {
opacity: 0.5;
z-index: 1;
}`,
    `:host.round-line-clickable .line.direction {
cursor: pointer;
}`
  ],
  className: function(t) {
    var e = t.props.roundClickable;
    return e === !0 || e === "line" ? pt("round-line-clickable") : "";
  },
  requestStyle: function() {
    return ["borderRadius"];
  },
  requestChildStyle: function() {
    return ["borderRadius"];
  },
  render: function(t, e) {
    var r = t.getState(), n = r.target, a = r.width, i = r.height, o = r.allMatrix, s = r.is3d, l = r.left, u = r.top, d = r.borderRadiusState, f = t.props, c = f.minRoundControls, v = c === void 0 ? [0, 0] : c, g = f.maxRoundControls, h = g === void 0 ? [4, 4] : g, m = f.zoom, b = f.roundPadding, x = b === void 0 ? 0 : b, C = f.isDisplayShadowRoundControls, w = f.groupable;
    if (!n)
      return null;
    var M = d || us(t), S = s ? 4 : 3, E = ss(M, a, i, v, !0);
    if (!E)
      return null;
    var T = 0, R = 0, $ = w ? [0, 0] : [l, u];
    return E.map(function(_, B) {
      var A = _.horizontal, G = _.vertical, N = _.direction || "", W = K([], O(_.pos), !1);
      R += Math.abs(A), T += Math.abs(G), A && N.indexOf("n") > -1 && (W[1] -= x), G && N.indexOf("w") > -1 && (W[0] -= x), A && N.indexOf("s") > -1 && (W[1] += x), G && N.indexOf("e") > -1 && (W[0] += x);
      var X = gt(Nt(o, W, S), $), V = C && C !== "horizontal", j = _.vertical ? T <= h[1] && (V || !_.virtual) : R <= h[0] && (C || !_.virtual);
      return e.createElement("div", { key: "borderRadiusControl".concat(B), className: pt("control", "border-radius", _.vertical ? "vertical" : "", _.virtual ? "virtual" : ""), "data-radius-index": B, style: {
        display: j ? "block" : "none",
        transform: "translate(".concat(X[0], "px, ").concat(X[1], "px) scale(").concat(m, ")")
      } });
    });
  },
  dragControlCondition: function(t, e) {
    if (!e.inputEvent || e.isRequest)
      return !1;
    var r = e.inputEvent.target.getAttribute("class") || "";
    return r.indexOf("border-radius") > -1 || r.indexOf("moveable-line") > -1 && r.indexOf("moveable-direction") > -1;
  },
  dragGroupControlCondition: function(t, e) {
    return this.dragControlCondition(t, e);
  },
  dragControlStart: function(t, e) {
    var r = e.inputEvent, n = e.datas, a = r.target, i = a.getAttribute("class") || "", o = i.indexOf("border-radius") > -1, s = i.indexOf("moveable-line") > -1 && i.indexOf("moveable-direction") > -1, l = o ? parseInt(a.getAttribute("data-radius-index"), 10) : -1, u = -1;
    if (s) {
      var d = a.getAttribute("data-line-key") || "";
      d && (u = parseInt(d.replace(/render-line-/g, ""), 10), isNaN(u) && (u = -1));
    }
    if (!o && !s)
      return !1;
    var f = Et(t, e, {}), c = it(t, "onRoundStart", f);
    if (c === !1)
      return !1;
    n.lineIndex = u, n.controlIndex = l, n.isControl = o, n.isLine = s, pr(t, e);
    var v = t.props, g = v.roundRelative, h = v.minRoundControls, m = h === void 0 ? [0, 0] : h, b = t.state, x = b.width, C = b.height;
    n.isRound = !0, n.prevDist = [0, 0];
    var w = us(t), M = ss(w || "", x, C, m, !0) || [];
    return n.controlPoses = M, b.borderRadiusState = Qi(M, g, x, C).styles.join(" "), f;
  },
  dragControl: function(t, e) {
    var r = e.datas, n = r.controlPoses;
    if (!r.isRound || !r.isControl || !n.length)
      return !1;
    var a = r.controlIndex, i = O(Ae(e), 2), o = i[0], s = i[1], l = [o, s], u = gt(l, r.prevDist), d = t.props.maxRoundControls, f = d === void 0 ? [4, 4] : d, c = t.state, v = c.width, g = c.height, h = n[a], m = h.vertical, b = h.horizontal, x = n.map(function(w) {
      var M = w.horizontal, S = w.vertical, E = [
        M * b * l[0],
        S * m * l[1]
      ];
      if (M) {
        if (f[0] === 1)
          return E;
        if (f[0] < 4 && M !== b)
          return E;
      } else {
        if (f[1] === 0)
          return E[1] = S * b * l[0] / v * g, E;
        if (m) {
          if (f[1] === 1)
            return E;
          if (f[1] < 4 && S !== m)
            return E;
        }
      }
      return [0, 0];
    });
    x[a] = l;
    var C = n.map(function(w, M) {
      return I(I({}, w), { pos: $t(w.pos, x[M]) });
    });
    return a < 4 ? C.slice(0, a + 1).forEach(function(w) {
      w.virtual = !1;
    }) : C.slice(4, a + 1).forEach(function(w) {
      w.virtual = !1;
    }), r.prevDist = [o, s], ls(t, e, l, u, C);
  },
  dragControlEnd: function(t, e) {
    var r = t.state;
    r.borderRadiusState = "";
    var n = e.datas, a = e.isDouble;
    if (!n.isRound)
      return !1;
    var i = n.isControl, o = n.controlIndex, s = n.isLine, l = n.lineIndex, u = n.controlPoses, d = u.filter(function(b) {
      var x = b.virtual;
      return x;
    }).length, f = t.props.roundClickable, c = f === void 0 ? !0 : f;
    if (a && c) {
      if (i && (c === !0 || c === "control"))
        cp(u, o);
      else if (s && (c === !0 || c === "line")) {
        var v = O(xl(t, e), 2), g = v[0], h = v[1];
        up(u, l, g, h);
      }
      d !== u.filter(function(b) {
        var x = b.virtual;
        return x;
      }).length && ls(t, e, [0, 0], [0, 0], u);
    }
    var m = ve(t, e, {});
    return it(t, "onRoundEnd", m), r.borderRadiusState = "", m;
  },
  dragGroupControlStart: function(t, e) {
    var r = this.dragControlStart(t, e);
    if (!r)
      return !1;
    var n = t.moveables, a = t.props.targets, i = Ee(t, "roundable", e), o = I({ targets: t.props.targets, events: i.map(function(s, l) {
      return I(I({}, s), { target: a[l], moveable: n[l], currentTarget: n[l] });
    }) }, r);
    return it(t, "onRoundGroupStart", o), r;
  },
  dragGroupControl: function(t, e) {
    var r = this.dragControl(t, e);
    if (!r)
      return !1;
    var n = t.moveables, a = t.props.targets, i = Ee(t, "roundable", e), o = I({ targets: t.props.targets, events: i.map(function(s, l) {
      return I(I(I({}, s), { target: a[l], moveable: n[l], currentTarget: n[l] }), ie({
        borderRadius: r.borderRadius
      }, s));
    }) }, r);
    return it(t, "onRoundGroup", o), o;
  },
  dragGroupControlEnd: function(t, e) {
    var r = t.moveables, n = t.props.targets, a = Ee(t, "roundable", e);
    xa(t, "onRound", function(s) {
      var l = I({ targets: t.props.targets, events: a.map(function(u, d) {
        return I(I(I({}, u), { target: n[d], moveable: r[d], currentTarget: r[d] }), ie({
          borderRadius: s.borderRadius
        }, u));
      }) }, s);
      it(t, "onRoundGroup", l);
    });
    var i = this.dragControlEnd(t, e);
    if (!i)
      return !1;
    var o = I({ targets: t.props.targets, events: a.map(function(s, l) {
      var u;
      return I(I({}, s), { target: n[l], moveable: r[l], currentTarget: r[l], lastEvent: (u = s.datas) === null || u === void 0 ? void 0 : u.lastEvent });
    }) }, i);
    return it(t, "onRoundGroupEnd", o), o;
  },
  unset: function(t) {
    t.state.borderRadiusState = "";
  }
};
function vp(t, e) {
  var r = e ? 4 : 3, n = _t(r), a = "matrix".concat(e ? "3d" : "", "(").concat(n.join(","), ")");
  return t === a || t === "matrix(1,0,0,1,0,0)";
}
var mu = {
  isPinch: !0,
  name: "beforeRenderable",
  props: [],
  events: [
    "beforeRenderStart",
    "beforeRender",
    "beforeRenderEnd",
    "beforeRenderGroupStart",
    "beforeRenderGroup",
    "beforeRenderGroupEnd"
  ],
  dragRelation: "weak",
  setTransform: function(t, e) {
    var r = t.state, n = r.is3d, a = r.targetMatrix, i = r.inlineTransform, o = n ? "matrix3d(".concat(a.join(","), ")") : "matrix(".concat(sl(a, !0), ")"), s = !i || i === "none" ? o : i;
    e.datas.startTransforms = vp(s, n) ? [] : Ke(s);
  },
  resetStyle: function(t) {
    var e = t.datas;
    e.nextStyle = {}, e.nextTransforms = t.datas.startTransforms, e.nextTransformAppendedIndexes = [];
  },
  fillDragStartParams: function(t, e) {
    return Et(t, e, {
      setTransform: function(r) {
        e.datas.startTransforms = Xt(r) ? r : Ke(r);
      },
      isPinch: !!e.isPinch
    });
  },
  fillDragParams: function(t, e) {
    return Et(t, e, {
      isPinch: !!e.isPinch
    });
  },
  dragStart: function(t, e) {
    this.setTransform(t, e), this.resetStyle(e), it(t, "onBeforeRenderStart", this.fillDragStartParams(t, e));
  },
  drag: function(t, e) {
    e.datas.startTransforms || this.setTransform(t, e), this.resetStyle(e), it(t, "onBeforeRender", Et(t, e, {
      isPinch: !!e.isPinch
    }));
  },
  dragEnd: function(t, e) {
    e.datas.startTransforms || (this.setTransform(t, e), this.resetStyle(e)), it(t, "onBeforeRenderEnd", Et(t, e, {
      isPinch: !!e.isPinch,
      isDrag: e.isDrag
    }));
  },
  dragGroupStart: function(t, e) {
    var r = this;
    this.dragStart(t, e);
    var n = Ee(t, "beforeRenderable", e), a = t.moveables, i = n.map(function(o, s) {
      var l = a[s];
      return r.setTransform(l, o), r.resetStyle(o), r.fillDragStartParams(l, o);
    });
    it(t, "onBeforeRenderGroupStart", Et(t, e, {
      isPinch: !!e.isPinch,
      targets: t.props.targets,
      setTransform: function() {
      },
      events: i
    }));
  },
  dragGroup: function(t, e) {
    var r = this;
    this.drag(t, e);
    var n = Ee(t, "beforeRenderable", e), a = t.moveables, i = n.map(function(o, s) {
      var l = a[s];
      return r.resetStyle(o), r.fillDragParams(l, o);
    });
    it(t, "onBeforeRenderGroup", Et(t, e, {
      isPinch: !!e.isPinch,
      targets: t.props.targets,
      events: i
    }));
  },
  dragGroupEnd: function(t, e) {
    this.dragEnd(t, e), it(t, "onBeforeRenderGroupEnd", Et(t, e, {
      isPinch: !!e.isPinch,
      isDrag: e.isDrag,
      targets: t.props.targets
    }));
  },
  dragControlStart: function(t, e) {
    return this.dragStart(t, e);
  },
  dragControl: function(t, e) {
    return this.drag(t, e);
  },
  dragControlEnd: function(t, e) {
    return this.dragEnd(t, e);
  },
  dragGroupControlStart: function(t, e) {
    return this.dragGroupStart(t, e);
  },
  dragGroupControl: function(t, e) {
    return this.dragGroup(t, e);
  },
  dragGroupControlEnd: function(t, e) {
    return this.dragGroupEnd(t, e);
  }
}, yu = {
  name: "renderable",
  props: [],
  events: [
    "renderStart",
    "render",
    "renderEnd",
    "renderGroupStart",
    "renderGroup",
    "renderGroupEnd"
  ],
  dragRelation: "weak",
  dragStart: function(t, e) {
    it(t, "onRenderStart", Et(t, e, {
      isPinch: !!e.isPinch
    }));
  },
  drag: function(t, e) {
    it(t, "onRender", this.fillDragParams(t, e));
  },
  dragAfter: function(t, e) {
    return this.drag(t, e);
  },
  dragEnd: function(t, e) {
    it(t, "onRenderEnd", this.fillDragEndParams(t, e));
  },
  dragGroupStart: function(t, e) {
    it(t, "onRenderGroupStart", Et(t, e, {
      isPinch: !!e.isPinch,
      targets: t.props.targets
    }));
  },
  dragGroup: function(t, e) {
    var r = this, n = Ee(t, "beforeRenderable", e), a = t.moveables, i = n.map(function(o, s) {
      var l = a[s];
      return r.fillDragParams(l, o);
    });
    it(t, "onRenderGroup", Et(t, e, I(I({ isPinch: !!e.isPinch, targets: t.props.targets, transform: _n(e), transformObject: {} }, ie(Bn(e))), { events: i })));
  },
  dragGroupEnd: function(t, e) {
    var r = this, n = Ee(t, "beforeRenderable", e), a = t.moveables, i = n.map(function(o, s) {
      var l = a[s];
      return r.fillDragEndParams(l, o);
    });
    it(t, "onRenderGroupEnd", Et(t, e, I({ isPinch: !!e.isPinch, isDrag: e.isDrag, targets: t.props.targets, events: i, transformObject: {}, transform: _n(e) }, ie(Bn(e)))));
  },
  dragControlStart: function(t, e) {
    return this.dragStart(t, e);
  },
  dragControl: function(t, e) {
    return this.drag(t, e);
  },
  dragControlAfter: function(t, e) {
    return this.dragAfter(t, e);
  },
  dragControlEnd: function(t, e) {
    return this.dragEnd(t, e);
  },
  dragGroupControlStart: function(t, e) {
    return this.dragGroupStart(t, e);
  },
  dragGroupControl: function(t, e) {
    return this.dragGroup(t, e);
  },
  dragGroupControlEnd: function(t, e) {
    return this.dragGroupEnd(t, e);
  },
  fillDragParams: function(t, e) {
    var r = {};
    return Rr(Qn(e) || []).forEach(function(n) {
      r[n.name] = n.functionValue;
    }), Et(t, e, I({ isPinch: !!e.isPinch, transformObject: r, transform: _n(e) }, ie(Bn(e))));
  },
  fillDragEndParams: function(t, e) {
    var r = {};
    return Rr(Qn(e) || []).forEach(function(n) {
      r[n.name] = n.functionValue;
    }), Et(t, e, I({ isPinch: !!e.isPinch, isDrag: e.isDrag, transformObject: r, transform: _n(e) }, ie(Bn(e))));
  }
};
function an(t, e, r, n, a, i, o) {
  i.clientDistX = i.distX, i.clientDistY = i.distY;
  var s = a === "Start", l = a === "End", u = a === "After", d = t.state.target, f = i.isRequest, c = n.indexOf("Control") > -1;
  if (!d || s && c && !f && t.areaElement === i.inputEvent.target)
    return !1;
  var v = K([], O(e), !1);
  if (f) {
    var g = i.requestAble;
    v.some(function(B) {
      return B.name === g;
    }) || v.push.apply(v, K([], O(t.props.ables.filter(function(B) {
      return B.name === g;
    })), !1));
  }
  if (!v.length || v.every(function(B) {
    return B.dragRelation;
  }))
    return !1;
  var h = i.inputEvent, m;
  l && h && (m = document.elementFromPoint(i.clientX, i.clientY) || h.target);
  var b = !1, x = function() {
    var B;
    b = !0, (B = i.stop) === null || B === void 0 || B.call(i);
  }, C = s && (!t.targetGesto || !t.controlGesto || !t.targetGesto.isFlag() || !t.controlGesto.isFlag());
  C && t.updateRect(a, !0, !1);
  var w = i.datas, M = c ? "controlGesto" : "targetGesto", S = t[M], E = function(B, A, G) {
    if (!(A in B) || S !== t[M])
      return !1;
    var N = B.name, W = w[N] || (w[N] = {});
    if (s && (W.isEventStart = !G || !B[G] || B[G](t, i)), !W.isEventStart)
      return !1;
    var X = B[A](t, I(I({}, i), { stop: x, datas: W, originalDatas: w, inputTarget: m }));
    return t._emitter.off(), s && X === !1 && (W.isEventStart = !1), X;
  };
  C && v.forEach(function(B) {
    B.unset && B.unset(t);
  }), E(mu, "drag".concat(n).concat(a));
  var T = 0, R = 0;
  r.forEach(function(B) {
    if (b)
      return !1;
    var A = "".concat(B).concat(n).concat(a), G = "".concat(B).concat(n, "Condition");
    a === "" && !f && Bv(t.state, i);
    var N = v.filter(function(V) {
      return V[A];
    });
    N = N.filter(function(V, j) {
      return V.name && N.indexOf(V) === j;
    });
    var W = N.filter(function(V) {
      return E(V, A, G);
    }), X = W.length;
    b && ++T, X && ++R, !b && s && N.length && !X && (T += N.filter(function(V) {
      var j = V.name, U = w[j];
      return U.isEventStart ? V.dragRelation !== "strong" : !1;
    }).length ? 1 : 0);
  }), (!u || R) && E(yu, "drag".concat(n).concat(a));
  var $ = S !== t[M] || T === r.length;
  if ((l || b || $) && (t.state.gestos = {}, t.moveables && t.moveables.forEach(function(B) {
    B.state.gestos = {};
  }), v.forEach(function(B) {
    B.unset && B.unset(t);
  })), s && !$ && !f && R && t.props.preventDefault && i?.preventDefault(), t.isUnmounted || $)
    return !1;
  if (!s && R && !o || l) {
    var _ = t.props.flushSync || Ul;
    _(function() {
      t.updateRect(l ? a : "", !0, !1), t.forceUpdate();
    });
  }
  return !s && !l && !u && R && !o && an(t, e, r, n, a + "After", i), !0;
}
function eo(t, e) {
  return function(r, n) {
    var a;
    n === void 0 && (n = r.inputEvent.target);
    var i = n, o = t.areaElement, s = t._dragTarget;
    return !s || !e && (!((a = t.controlGesto) === null || a === void 0) && a.isFlag()) ? !1 : i === s || s.contains(i) || i === o || !t.isMoveableElement(i) && !t.controlBox.contains(i) || Ut(i, "moveable-area") || Ut(i, "moveable-padding") || Ut(i, "moveable-edgeDraggable");
  };
}
function bu(t, e, r) {
  var n = t.controlBox, a = [], i = t.props, o = i.dragArea, s = t.state.target, l = i.dragTarget;
  a.push(n), (!o || l) && a.push(e), !o && l && s && e !== s && i.dragTargetSelf && a.push(s);
  var u = eo(t);
  return Cu(t, a, "targetAbles", r, {
    dragStart: u,
    pinchStart: u
  });
}
function xu(t, e) {
  var r = t.controlBox, n = [];
  n.push(r);
  var a = eo(t, !0), i = function(o, s) {
    if (s === void 0 && (s = o.inputEvent.target), s === r)
      return !0;
    var l = a(o, s);
    return !l;
  };
  return Cu(t, n, "controlAbles", e, {
    dragStart: i,
    pinchStart: i
  });
}
function Cu(t, e, r, n, a) {
  a === void 0 && (a = {});
  var i = r === "targetAbles", o = t.props, s = o.pinchOutside, l = o.pinchThreshold, u = o.preventClickEventOnDrag, d = o.preventClickDefault, f = o.checkInput, c = o.dragFocusedInput, v = o.preventDefault, g = v === void 0 ? !0 : v, h = o.preventRightClick, m = h === void 0 ? !0 : h, b = o.preventWheelClick, x = b === void 0 ? !0 : b, C = o.dragContainer, w = Ie(C, !0), M = {
    preventDefault: g,
    preventRightClick: m,
    preventWheelClick: x,
    container: w || Ue(t.getControlBoxElement()),
    pinchThreshold: l,
    pinchOutside: s,
    preventClickEventOnDrag: i ? u : !1,
    preventClickEventOnDragStart: i ? d : !1,
    preventClickEventByCondition: i ? null : function(T) {
      return t.controlBox.contains(T.target);
    },
    checkInput: i ? f : !1,
    dragFocusedInput: c
  }, S = new Nc(e, M), E = n === "Control";
  return ["drag", "pinch"].forEach(function(T) {
    ["Start", "", "End"].forEach(function(R) {
      S.on("".concat(T).concat(R), function($) {
        var _, B = $.eventType, A = T === "drag" && $.isPinch;
        if (a[B] && !a[B]($)) {
          $.stop();
          return;
        }
        if (!A) {
          var G = T === "drag" ? [T] : ["drag", T], N = K([], O(t[r]), !1), W = an(t, N, G, n, R, $);
          W ? (t.props.stopPropagation || R === "Start" && E) && ((_ = $?.inputEvent) === null || _ === void 0 || _.stopPropagation()) : $.stop();
        }
      });
    });
  }), S;
}
var pp = /* @__PURE__ */ (function() {
  function t(e, r, n) {
    var a = this;
    this.target = e, this.moveable = r, this.eventName = n, this.ables = [], this._onEvent = function(i) {
      var o = a.eventName, s = a.moveable;
      s.state.disableNativeEvent || a.ables.forEach(function(l) {
        l[o](s, {
          inputEvent: i
        });
      });
    }, e.addEventListener(n.toLowerCase(), this._onEvent);
  }
  return t.prototype.setAbles = function(e) {
    this.ables = e;
  }, t.prototype.destroy = function() {
    this.target.removeEventListener(this.eventName.toLowerCase(), this._onEvent), this.target = null, this.moveable = null;
  }, t;
})();
function gp(t, e, r, n) {
  var a;
  r === void 0 && (r = e);
  var i = Pl(t, e), o = i.matrixes, s = i.is3d, l = i.targetMatrix, u = i.transformOrigin, d = i.targetOrigin, f = i.offsetContainer, c = i.hasFixed, v = i.zoom, g = kf(f, r), h = g.matrixes, m = g.is3d, b = g.offsetContainer, x = g.zoom, C = n, w = 4, M = t.tagName.toLowerCase() !== "svg" && "ownerSVGElement" in t, S = l, E = _t(w), T = _t(w), R = _t(w), $ = _t(w), _ = o.length, B = h.map(function(j) {
    return I(I({}, j), { matrix: j.matrix ? K([], O(j.matrix), !1) : void 0 });
  }).reverse();
  o.reverse(), !s && C && (S = Me(S, 3, 4), gi(o)), !m && C && gi(B), B.forEach(function(j) {
    T = At(T, j.matrix, w);
  });
  var A = r || tr(t), G = ((a = B[0]) === null || a === void 0 ? void 0 : a.target) || dn(A, A, !0).offsetParent, N = B.slice(1).reduce(function(j, U) {
    return At(j, U.matrix, w);
  }, _t(w));
  o.forEach(function(j, U) {
    if (_ - 2 === U && (R = E.slice()), _ - 1 === U && ($ = E.slice()), !j.matrix) {
      var F = o[U + 1], rt = Iv(j, F, G, w, At(N, E, w));
      j.matrix = cr(rt, w);
    }
    E = At(E, j.matrix, w);
  });
  var W = !M && s;
  S || (S = _t(W ? 4 : 3));
  var X = ba(M && S.length === 16 ? Me(S, 4, 3) : S, W), V = T;
  return T = il(T, w, w), {
    hasZoom: v !== 1 || x !== 1,
    hasFixed: c,
    matrixes: o,
    rootMatrix: T,
    originalRootMatrix: V,
    beforeMatrix: R,
    offsetMatrix: $,
    allMatrix: E,
    targetMatrix: S,
    targetTransform: X,
    inlineTransform: t.style.transform,
    transformOrigin: u,
    targetOrigin: d,
    is3d: C,
    offsetContainer: f,
    offsetRootContainer: b
  };
}
function hp(t, e, r, n) {
  r === void 0 && (r = e);
  var a = 0, i = 0, o = 0, s = {}, l = Ql(t);
  if (t && (a = l.offsetWidth, i = l.offsetHeight), t) {
    var u = gp(t, e, r, n), d = Mr(u.allMatrix, u.transformOrigin, a, i);
    s = I(I({}, u), d);
    var f = Mr(u.allMatrix, [50, 50], 100, 100);
    o = tu([f.pos1, f.pos2], f.direction);
  }
  var c = 4;
  return I(I(I({ hasZoom: !1, width: a, height: i, rotation: o }, l), { originalRootMatrix: _t(c), rootMatrix: _t(c), beforeMatrix: _t(c), offsetMatrix: _t(c), allMatrix: _t(c), targetMatrix: _t(c), targetTransform: "", inlineTransform: "", transformOrigin: [0, 0], targetOrigin: [0, 0], is3d: !0, left: 0, top: 0, right: 0, bottom: 0, origin: [0, 0], pos1: [0, 0], pos2: [0, 0], pos3: [0, 0], pos4: [0, 0], direction: 1, hasFixed: !1, offsetContainer: null, offsetRootContainer: null, matrixes: [] }), s);
}
function bi(t, e, r, n, a, i) {
  i === void 0 && (i = []);
  var o = 1, s = [0, 0], l = Gn(), u = Gn(), d = Gn(), f = Gn(), c = [0, 0], v = {}, g = hp(e, r, a, !0);
  if (e) {
    var h = ce(e);
    i.forEach(function(B) {
      v[B] = h(B);
    });
    var m = g.is3d ? 4 : 3, b = Mr(g.offsetMatrix, $t(g.transformOrigin, ol(g.targetMatrix, m)), g.width, g.height);
    o = b.direction, s = $t(b.origin, [b.left - g.left, b.top - g.top]), f = nn(g.offsetRootContainer);
    var x = dn(n, n, !0).offsetParent || g.offsetRootContainer;
    if (g.hasZoom) {
      var C = Mr(At(g.originalRootMatrix, g.allMatrix), g.transformOrigin, g.width, g.height), w = Mr(g.originalRootMatrix, na(ce(x)("transformOrigin")).map(function(B) {
        return parseFloat(B);
      }), x.offsetWidth, x.offsetHeight);
      if (l = Ya(C, f), d = Ya(w, f, x, !0), t) {
        var M = C.left, S = C.top;
        u = Ya({
          left: M,
          top: S,
          bottom: S,
          right: S
        }, f);
      }
    } else {
      l = nn(e), d = Tf(x), t && (u = nn(t));
      var E = d.left, T = d.top, R = d.clientLeft, $ = d.clientTop, _ = [
        l.left - E,
        l.top - T
      ];
      c = gt(Ar(g.rootMatrix, _, 4), [R + g.left, $ + g.top]);
    }
  }
  return I({ targetClientRect: l, containerClientRect: d, moveableClientRect: u, rootContainerClientRect: f, beforeDirection: o, beforeOrigin: s, originalBeforeOrigin: s, target: e, style: v, offsetDelta: c }, g);
}
function ds(t) {
  var e = t.pos1, r = t.pos2, n = t.pos3, a = t.pos4;
  if (!e || !r || !n || !a)
    return null;
  var i = fr([e, r, n, a]), o = [i.minX, i.minY], s = gt(t.origin, o);
  return e = gt(e, o), r = gt(r, o), n = gt(n, o), a = gt(a, o), I(I({}, t), {
    left: t.left,
    top: t.top,
    posDelta: o,
    pos1: e,
    pos2: r,
    pos3: n,
    pos4: a,
    origin: s,
    beforeOrigin: s,
    // originalBeforeOrigin: origin,
    isPersisted: !0
  });
}
var _r = /* @__PURE__ */ (function(t) {
  yn(e, t);
  function e() {
    var r = t !== null && t.apply(this, arguments) || this;
    return r.state = I({ container: null, gestos: {}, renderLines: [
      [[0, 0], [0, 0]],
      [[0, 0], [0, 0]],
      [[0, 0], [0, 0]],
      [[0, 0], [0, 0]]
    ], renderPoses: [[0, 0], [0, 0], [0, 0], [0, 0]], disableNativeEvent: !1, posDelta: [0, 0] }, bi(null)), r.renderState = {}, r.enabledAbles = [], r.targetAbles = [], r.controlAbles = [], r.rotation = 0, r.scale = [1, 1], r.isMoveableMounted = !1, r.isUnmounted = !1, r.events = {
      mouseEnter: null,
      mouseLeave: null
    }, r._emitter = new ca(), r._prevOriginalDragTarget = null, r._originalDragTarget = null, r._prevDragTarget = null, r._dragTarget = null, r._prevPropTarget = null, r._propTarget = null, r._prevDragArea = !1, r._isPropTargetChanged = !1, r._hasFirstTarget = !1, r._reiszeObserver = null, r._observerId = 0, r._mutationObserver = null, r._rootContainer = null, r._viewContainer = null, r._viewClassNames = [], r._store = {}, r.checkUpdateRect = function() {
      if (!r.isDragging()) {
        var n = r.props.parentMoveable;
        if (n) {
          n.checkUpdateRect();
          return;
        }
        Rd(r._observerId), r._observerId = Os(function() {
          r.isDragging() || r.updateRect();
        });
      }
    }, r._onPreventClick = function(n) {
      n.stopPropagation(), n.preventDefault();
    }, r;
  }
  return e.prototype.render = function() {
    var r = this.props, n = this.getState(), a = r.parentPosition, i = r.className, o = r.target, s = r.zoom, l = r.cspNonce, u = r.translateZ, d = r.cssStyled, f = r.groupable, c = r.linePadding, v = r.controlPadding;
    this._checkUpdateRootContainer(), this.checkUpdate(), this.updateRenderPoses();
    var g = O(a || [0, 0], 2), h = g[0], m = g[1], b = n.left, x = n.top, C = n.target, w = n.direction, M = n.hasFixed, S = n.offsetDelta, E = r.targets, T = this.isDragging(), R = {};
    this.getEnabledAbles().forEach(function(N) {
      R["data-able-".concat(N.name.toLowerCase())] = !0;
    });
    var $ = this._getAbleClassName(), _ = E && E.length && (C || f) || o || !this._hasFirstTarget && this.state.isPersisted, B = this.controlBox || this.props.firstRenderState || this.props.persistData, A = [b - h, x - m];
    !f && r.useAccuratePosition && (A[0] += S[0], A[1] += S[1]);
    var G = {
      position: M ? "fixed" : "absolute",
      display: _ ? "block" : "none",
      visibility: B ? "visible" : "hidden",
      transform: "translate3d(".concat(A[0], "px, ").concat(A[1], "px, ").concat(u, ")"),
      "--zoom": s,
      "--zoompx": "".concat(s, "px")
    };
    return c && (G["--moveable-line-padding"] = c), v && (G["--moveable-control-padding"] = v), De(
      d,
      I({ cspNonce: l, ref: Ge(this, "controlBox"), className: "".concat(pt("control-box", w === -1 ? "reverse" : "", T ? "dragging" : ""), " ").concat($, " ").concat(i) }, R, { onClick: this._onPreventClick, style: G }),
      this.renderAbles(),
      this._renderLines()
    );
  }, e.prototype.componentDidMount = function() {
    this.isMoveableMounted = !0, this.isUnmounted = !1;
    var r = this.props, n = r.parentMoveable, a = r.container;
    this._checkUpdateRootContainer(), this._checkUpdateViewContainer(), this._updateTargets(), this._updateNativeEvents(), this._updateEvents(), this.updateCheckInput(), this._updateObserver(this.props), !a && !n && !this.state.isPersisted && (this.updateRect("", !1, !1), this.forceUpdate());
  }, e.prototype.componentDidUpdate = function(r) {
    this._checkUpdateRootContainer(), this._checkUpdateViewContainer(), this._updateNativeEvents(), this._updateTargets(), this._updateEvents(), this.updateCheckInput(), this._updateObserver(r);
  }, e.prototype.componentWillUnmount = function() {
    var r, n;
    this.isMoveableMounted = !1, this.isUnmounted = !0, this._emitter.off(), (r = this._reiszeObserver) === null || r === void 0 || r.disconnect(), (n = this._mutationObserver) === null || n === void 0 || n.disconnect();
    var a = this._viewContainer;
    a && this._changeAbleViewClassNames([]), Dr(this, !1), Dr(this, !0);
    var i = this.events;
    for (var o in i) {
      var s = i[o];
      s && s.destroy();
    }
  }, e.prototype.getTargets = function() {
    var r = this.props.target;
    return r ? [r] : [];
  }, e.prototype.getAble = function(r) {
    var n = this.props.ables || [];
    return de(n, function(a) {
      return a.name === r;
    });
  }, e.prototype.getContainer = function() {
    var r = this.props, n = r.parentMoveable, a = r.wrapperMoveable, i = r.container;
    return i || a && a.getContainer() || n && n.getContainer() || this.controlBox.parentElement;
  }, e.prototype.getControlBoxElement = function() {
    return this.controlBox;
  }, e.prototype.getDragElement = function() {
    return this._dragTarget;
  }, e.prototype.isMoveableElement = function(r) {
    var n;
    return r && (((n = r.getAttribute) === null || n === void 0 ? void 0 : n.call(r, "class")) || "").indexOf(Bi) > -1;
  }, e.prototype.dragStart = function(r, n) {
    n === void 0 && (n = r.target);
    var a = this.targetGesto, i = this.controlGesto;
    return a && eo(this)({ inputEvent: r }, n) ? a.isFlag() || a.triggerDragStart(r) : i && this.isMoveableElement(n) && (i.isFlag() || i.triggerDragStart(r)), this;
  }, e.prototype.hitTest = function(r) {
    var n = this.state, a = n.target, i = n.pos1, o = n.pos2, s = n.pos3, l = n.pos4, u = n.targetClientRect;
    if (!a)
      return 0;
    var d;
    if (zr(r)) {
      var f = r.getBoundingClientRect();
      d = {
        left: f.left,
        top: f.top,
        width: f.width,
        height: f.height
      };
    } else
      d = I({ width: 0, height: 0 }, r);
    var c = d.left, v = d.top, g = d.width, h = d.height, m = Oo([i, o, l, s], u), b = Oc(m, [
      [c, v],
      [c + g, v],
      [c + g, v + h],
      [c, v + h]
    ]), x = dl(m);
    return !b || !x ? 0 : Math.min(100, b / x * 100);
  }, e.prototype.isInside = function(r, n) {
    var a = this.state, i = a.target, o = a.pos1, s = a.pos2, l = a.pos3, u = a.pos4, d = a.targetClientRect;
    return i ? ri([r, n], Oo([o, s, u, l], d)) : !1;
  }, e.prototype.updateRect = function(r, n, a) {
    a === void 0 && (a = !0);
    var i = this.props, o = !i.parentPosition && !i.wrapperMoveable;
    o && Ir(!0);
    var s = i.parentMoveable, l = this.state, u = l.target || i.target, d = this.getContainer(), f = s ? s._rootContainer : this._rootContainer, c = bi(this.controlBox, u, d, d, f || d, this._getRequestStyles());
    if (!u && this._hasFirstTarget && i.persistData) {
      var v = ds(i.persistData);
      for (var g in v)
        c[g] = v[g];
    }
    o && Ir(), this.updateState(c, s ? !1 : a);
  }, e.prototype.isDragging = function(r) {
    var n, a, i = this.targetGesto, o = this.controlGesto;
    if (i?.isFlag()) {
      if (!r)
        return !0;
      var s = i.getEventData();
      return !!(!((n = s[r]) === null || n === void 0) && n.isEventStart);
    }
    if (o?.isFlag()) {
      if (!r)
        return !0;
      var s = o.getEventData();
      return !!(!((a = s[r]) === null || a === void 0) && a.isEventStart);
    }
    return !1;
  }, e.prototype.updateTarget = function(r) {
    this.updateRect(r, !0);
  }, e.prototype.getRect = function() {
    var r = this.state, n = be(this.state), a = O(n, 4), i = a[0], o = a[1], s = a[2], l = a[3], u = me(n), d = r.width, f = r.height, c = u.width, v = u.height, g = u.left, h = u.top, m = [r.left, r.top], b = $t(m, r.origin), x = $t(m, r.beforeOrigin), C = r.transformOrigin;
    return {
      width: c,
      height: v,
      left: g,
      top: h,
      pos1: i,
      pos2: o,
      pos3: s,
      pos4: l,
      offsetWidth: d,
      offsetHeight: f,
      beforeOrigin: x,
      origin: b,
      transformOrigin: C,
      rotation: this.getRotation()
    };
  }, e.prototype.getManager = function() {
    return this;
  }, e.prototype.stopDrag = function(r) {
    if (!r || r === "target") {
      var n = this.targetGesto;
      n?.isIdle() === !1 && hi(this, !1), n?.stop();
    }
    if (!r || r === "control") {
      var n = this.controlGesto;
      n?.isIdle() === !1 && hi(this, !0), n?.stop();
    }
  }, e.prototype.getRotation = function() {
    var r = this.state, n = r.pos1, a = r.pos2, i = r.direction;
    return Nv(n, a, i);
  }, e.prototype.request = function(r, n, a) {
    n === void 0 && (n = {});
    var i = this, o = i.props, s = o.parentMoveable || o.wrapperMoveable || i, l = s.props.ables, u = o.groupable, d = de(l, function(b) {
      return b.name === r;
    });
    if (this.isDragging() || !d || !d.request)
      return {
        request: function() {
          return this;
        },
        requestEnd: function() {
          return this;
        }
      };
    var f = d.request(i), c = a || n.isInstant, v = f.isControl ? "controlAbles" : "targetAbles", g = "".concat(u ? "Group" : "").concat(f.isControl ? "Control" : ""), h = K([], O(s[v]), !1), m = {
      request: function(b) {
        return an(i, h, ["drag"], g, "", I(I({}, f.request(b)), { requestAble: r, isRequest: !0 }), c), m;
      },
      requestEnd: function() {
        return an(i, h, ["drag"], g, "End", I(I({}, f.requestEnd()), { requestAble: r, isRequest: !0 }), c), m;
      }
    };
    return an(i, h, ["drag"], g, "Start", I(I({}, f.requestStart(n)), { requestAble: r, isRequest: !0 }), c), c ? m.request(n).requestEnd() : m;
  }, e.prototype.getMoveables = function() {
    return [this];
  }, e.prototype.destroy = function() {
    this.componentWillUnmount();
  }, e.prototype.updateRenderPoses = function() {
    var r = this.getState(), n = this.props, a = n.padding, i = r.originalBeforeOrigin, o = r.transformOrigin, s = r.allMatrix, l = r.is3d, u = r.pos1, d = r.pos2, f = r.pos3, c = r.pos4, v = r.left, g = r.top, h = r.isPersisted, m = n.zoom || 1;
    if (!a && m <= 1) {
      r.renderPoses = [
        u,
        d,
        f,
        c
      ], r.renderLines = [
        [u, d],
        [d, c],
        [c, f],
        [f, u]
      ];
      return;
    }
    var b = du(a || {}), x = b.left, C = b.top, w = b.bottom, M = b.right, S = l ? 4 : 3, E = [];
    h ? E = o : this.controlBox && n.groupable ? E = i : E = $t(i, [v, g]);
    var T = Zn(S, cr(E.map(function(G) {
      return -G;
    }), S), s, cr(o, S)), R = he(T, u, [-x, -C], S), $ = he(T, d, [M, -C], S), _ = he(T, f, [-x, w], S), B = he(T, c, [M, w], S);
    r.renderPoses = [
      R,
      $,
      _,
      B
    ], r.renderLines = [
      [R, $],
      [$, B],
      [B, _],
      [_, R]
    ];
    {
      var A = m / 2;
      r.renderLines = [
        [
          he(T, u, [-x - A, -C], S),
          he(T, d, [M + A, -C], S)
        ],
        [
          he(T, d, [M, -C - A], S),
          he(T, c, [M, w + A], S)
        ],
        [
          he(T, c, [M + A, w], S),
          he(T, f, [-x - A, w], S)
        ],
        [
          he(T, f, [-x, w + A], S),
          he(T, u, [-x, -C - A], S)
        ]
      ];
    }
  }, e.prototype.checkUpdate = function() {
    this._isPropTargetChanged = !1;
    var r = this.props, n = r.target, a = r.container, i = r.parentMoveable, o = this.state, s = o.target, l = o.container;
    if (!(!s && !n)) {
      this.updateAbles();
      var u = !mi(s, n), d = u || !mi(l, a);
      if (d) {
        var f = a || this.controlBox;
        f && this.unsetAbles(), this.updateState({ target: n, container: a }), !i && f && this.updateRect("End", !1, !1), this._isPropTargetChanged = u;
      }
    }
  }, e.prototype.waitToChangeTarget = function() {
    return new Promise(function() {
    });
  }, e.prototype.triggerEvent = function(r, n) {
    var a = this.props;
    if (this._emitter.trigger(r, n), a.parentMoveable && n.isRequest && !n.isRequestChild)
      return a.parentMoveable.triggerEvent(r, n, !0);
    var i = a[r];
    return i && i(n);
  }, e.prototype.useCSS = function(r, n) {
    var a = this.props.customStyledMap, i = r + n;
    return a[i] || (a[i] = vl(r, n)), a[i];
  }, e.prototype.getState = function() {
    var r, n = this.props;
    (n.target || !((r = n.targets) === null || r === void 0) && r.length) && (this._hasFirstTarget = !0);
    var a = this.controlBox, i = n.persistData, o = n.firstRenderState;
    if (o && !a)
      return o;
    if (!this._hasFirstTarget && i) {
      var s = ds(i);
      if (s)
        return this.updateState(s, !1), this.state;
    }
    return this.state.isPersisted = !1, this.state;
  }, e.prototype.updateSelectors = function() {
  }, e.prototype.unsetAbles = function() {
    var r = this;
    this.targetAbles.forEach(function(n) {
      n.unset && n.unset(r);
    });
  }, e.prototype.updateAbles = function(r, n) {
    r === void 0 && (r = this.props.ables), n === void 0 && (n = "");
    var a = this.props, i = a.triggerAblesSimultaneously, o = this.getEnabledAbles(r), s = "drag".concat(n, "Start"), l = "pinch".concat(n, "Start"), u = "drag".concat(n, "ControlStart"), d = Nn(o, [s, l], i), f = Nn(o, [u], i);
    this.enabledAbles = o, this.targetAbles = d, this.controlAbles = f;
  }, e.prototype.updateState = function(r, n) {
    if (n) {
      if (this.isUnmounted)
        return;
      this.setState(r);
    } else {
      var a = this.state;
      for (var i in r)
        a[i] = r[i];
    }
  }, e.prototype.getEnabledAbles = function(r) {
    r === void 0 && (r = this.props.ables);
    var n = this.props;
    return r.filter(function(a) {
      return a && (a.always && n[a.name] !== !1 || n[a.name]);
    });
  }, e.prototype.renderAbles = function() {
    var r = this, n = this.props, a = n.triggerAblesSimultaneously, i = {
      createElement: De
    };
    return this.renderState = {}, _v(ou(Nn(this.getEnabledAbles(), ["render"], a).map(function(o) {
      var s = o.render;
      return s(r, i) || [];
    })).filter(function(o) {
      return o;
    }), function(o) {
      var s = o.key;
      return s;
    }).map(function(o) {
      return o[0];
    });
  }, e.prototype.updateCheckInput = function() {
    this.targetGesto && (this.targetGesto.options.checkInput = this.props.checkInput);
  }, e.prototype._getRequestStyles = function() {
    var r = this.getEnabledAbles().reduce(function(n, a) {
      var i, o, s = (o = (i = a.requestStyle) === null || i === void 0 ? void 0 : i.call(a)) !== null && o !== void 0 ? o : [];
      return K(K([], O(n), !1), O(s), !1);
    }, K([], O(this.props.requestStyles || []), !1));
    return r;
  }, e.prototype._updateObserver = function(r) {
    this._updateResizeObserver(r), this._updateMutationObserver(r);
  }, e.prototype._updateEvents = function() {
    var r = this.targetAbles.length, n = this.controlAbles.length, a = this._dragTarget, i = !r && this.targetGesto || this._isTargetChanged(!0);
    i && (Dr(this, !1), this.updateState({ gestos: {} })), n || Dr(this, !0), a && r && !this.targetGesto && (this.targetGesto = bu(this, a, "")), !this.controlGesto && n && (this.controlGesto = xu(this, "Control"));
  }, e.prototype._updateTargets = function() {
    var r = this.props;
    this._prevPropTarget = this._propTarget, this._prevDragTarget = this._dragTarget, this._prevOriginalDragTarget = this._originalDragTarget, this._prevDragArea = r.dragArea, this._propTarget = r.target, this._originalDragTarget = r.dragTarget || r.target, this._dragTarget = Ie(this._originalDragTarget, !0);
  }, e.prototype._renderLines = function() {
    var r = this.props, n = r, a = n.zoom, i = n.hideDefaultLines, o = n.hideChildMoveableDefaultLines, s = n.parentMoveable;
    if (i || s && o)
      return [];
    var l = this.getState(), u = {
      createElement: De
    };
    return l.renderLines.map(function(d, f) {
      return un(u, "", d[0], d[1], a, "render-line-".concat(f));
    });
  }, e.prototype._isTargetChanged = function(r) {
    var n = this.props, a = n.dragTarget || n.target, i = this._prevOriginalDragTarget, o = this._prevDragArea, s = n.dragArea, l = !s && i !== a, u = (r || s) && o !== s;
    return l || u || this._prevPropTarget != this._propTarget;
  }, e.prototype._updateNativeEvents = function() {
    var r = this, n = this.props, a = n.dragArea ? this.areaElement : this.state.target, i = this.events, o = He(i);
    if (this._isTargetChanged())
      for (var s in i) {
        var l = i[s];
        l && l.destroy(), i[s] = null;
      }
    if (a) {
      var u = this.enabledAbles;
      o.forEach(function(d) {
        var f = Nn(u, [d]), c = f.length > 0, v = i[d];
        if (!c) {
          v && (v.destroy(), i[d] = null);
          return;
        }
        v || (v = new pp(a, r, d), i[d] = v), v.setAbles(f);
      });
    }
  }, e.prototype._checkUpdateRootContainer = function() {
    var r = this.props.rootContainer;
    !this._rootContainer && r && (this._rootContainer = Ie(r, !0));
  }, e.prototype._checkUpdateViewContainer = function() {
    var r = this.props.viewContainer;
    !this._viewContainer && r && (this._viewContainer = Ie(r, !0));
    var n = this._viewContainer;
    n && this._changeAbleViewClassNames(K(K([], O(this._getAbleViewClassNames()), !1), [
      this.isDragging() ? Xv : ""
    ], !1));
  }, e.prototype._changeAbleViewClassNames = function(r) {
    var n = this._viewContainer, a = iu(r.filter(Boolean), function(u) {
      return u;
    }).map(function(u) {
      var d = O(u, 1), f = d[0];
      return f;
    }), i = this._viewClassNames, o = vn(i, a), s = o.removed, l = o.added;
    s.forEach(function(u) {
      Gs(n, i[u]);
    }), l.forEach(function(u) {
      zs(n, a[u]);
    }), this._viewClassNames = a;
  }, e.prototype._getAbleViewClassNames = function() {
    var r = this;
    return (this.getEnabledAbles().map(function(n) {
      var a;
      return ((a = n.viewClassName) === null || a === void 0 ? void 0 : a.call(n, r)) || "";
    }).join(" ") + " ".concat(this._getAbleClassName("-view"))).split(/\s+/g);
  }, e.prototype._getAbleClassName = function(r) {
    var n = this;
    r === void 0 && (r = "");
    var a = this.getEnabledAbles(), i = this.targetGesto, o = this.controlGesto, s = i?.isFlag() ? i.getEventData() : {}, l = o?.isFlag() ? o.getEventData() : {};
    return a.map(function(u) {
      var d, f, c, v = u.name, g = ((d = u.className) === null || d === void 0 ? void 0 : d.call(u, n)) || "";
      return (!((f = s[v]) === null || f === void 0) && f.isEventStart || !((c = l[v]) === null || c === void 0) && c.isEventStart) && (g += " ".concat(pt("".concat(v).concat(r, "-dragging")))), g.trim();
    }).filter(Boolean).join(" ");
  }, e.prototype._updateResizeObserver = function(r) {
    var n, a = this.props, i = a.target, o = Ue(this.getControlBoxElement());
    if (!o.ResizeObserver || !i || !a.useResizeObserver) {
      (n = this._reiszeObserver) === null || n === void 0 || n.disconnect();
      return;
    }
    if (!(r.target === i && this._reiszeObserver)) {
      var s = new o.ResizeObserver(this.checkUpdateRect);
      s.observe(i, {
        box: "border-box"
      }), this._reiszeObserver = s;
    }
  }, e.prototype._updateMutationObserver = function(r) {
    var n = this, a, i = this.props, o = i.target, s = Ue(this.getControlBoxElement());
    if (!s.MutationObserver || !o || !i.useMutationObserver) {
      (a = this._mutationObserver) === null || a === void 0 || a.disconnect();
      return;
    }
    if (!(r.target === o && this._mutationObserver)) {
      var l = new s.MutationObserver(function(u) {
        var d, f;
        try {
          for (var c = Kc(u), v = c.next(); !v.done; v = c.next()) {
            var g = v.value;
            g.type === "attributes" && g.attributeName === "style" && n.checkUpdateRect();
          }
        } catch (h) {
          d = { error: h };
        } finally {
          try {
            v && !v.done && (f = c.return) && f.call(c);
          } finally {
            if (d) throw d.error;
          }
        }
      });
      l.observe(o, {
        attributes: !0
      }), this._mutationObserver = l;
    }
  }, e.defaultProps = {
    dragTargetSelf: !1,
    target: null,
    dragTarget: null,
    container: null,
    rootContainer: null,
    origin: !0,
    parentMoveable: null,
    wrapperMoveable: null,
    isWrapperMounted: !1,
    parentPosition: null,
    warpSelf: !1,
    svgOrigin: "",
    dragContainer: null,
    useResizeObserver: !1,
    useMutationObserver: !1,
    preventDefault: !0,
    preventRightClick: !0,
    preventWheelClick: !0,
    linePadding: 0,
    controlPadding: 0,
    ables: [],
    pinchThreshold: 20,
    dragArea: !1,
    passDragArea: !1,
    transformOrigin: "",
    className: "",
    zoom: 1,
    triggerAblesSimultaneously: !1,
    padding: {},
    pinchOutside: !0,
    checkInput: !1,
    dragFocusedInput: !1,
    groupable: !1,
    hideDefaultLines: !1,
    cspNonce: "",
    translateZ: 0,
    cssStyled: null,
    customStyledMap: {},
    props: {},
    stopPropagation: !1,
    preventClickDefault: !1,
    preventClickEventOnDrag: !0,
    flushSync: Ul,
    firstRenderState: null,
    persistData: null,
    viewContainer: null,
    requestStyles: [],
    useAccuratePosition: !1
  }, e;
})(Ys), ro = {
  name: "groupable",
  props: [
    "defaultGroupRotate",
    "useDefaultGroupRotate",
    "defaultGroupOrigin",
    "groupable",
    "groupableProps",
    "targetGroups",
    "hideChildMoveableDefaultLines"
  ],
  events: [],
  render: function(t, e) {
    var r, n = t.props, a = n.targets || [], i = t.getState(), o = i.left, s = i.top, l = i.isPersisted, u = n.zoom || 1, d = t.renderGroupRects, f = ((r = n.persistData) === null || r === void 0 ? void 0 : r.children) || [];
    l ? a = f.map(function() {
      return null;
    }) : f = [];
    var c = Er(t, "parentPosition", [o, s], function(g) {
      return g.join(",");
    }), v = Er(t, "requestStyles", t.getRequestChildStyles(), function(g) {
      return g.join(",");
    });
    return t.moveables = t.moveables.slice(0, a.length), K(K([], O(a.map(function(g, h) {
      return e.createElement(_r, { key: "moveable" + h, ref: ks(t, "moveables", h), target: g, origin: !1, requestStyles: v, cssStyled: n.cssStyled, customStyledMap: n.customStyledMap, useResizeObserver: n.useResizeObserver, useMutationObserver: n.useMutationObserver, hideChildMoveableDefaultLines: n.hideChildMoveableDefaultLines, parentMoveable: t, parentPosition: [o, s], persistData: f[h], zoom: u });
    })), !1), O(ou(d.map(function(g, h) {
      var m = g.pos1, b = g.pos2, x = g.pos3, C = g.pos4, w = [m, b, x, C];
      return [
        [0, 1],
        [1, 3],
        [3, 2],
        [2, 0]
      ].map(function(M, S) {
        var E = O(M, 2), T = E[0], R = E[1];
        return un(e, "", gt(w[T], c), gt(w[R], c), u, "group-rect-".concat(h, "-").concat(S));
      });
    }))), !1);
  }
}, mp = bn("clickable", {
  props: [
    "clickable"
  ],
  events: [
    "click",
    "clickGroup"
  ],
  always: !0,
  dragRelation: "weak",
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  dragStart: function() {
  },
  dragControlStart: function() {
  },
  dragGroupStart: function(t, e) {
    e.datas.inputTarget = e.inputEvent && e.inputEvent.target;
  },
  dragEnd: function(t, e) {
    var r = t.props.target, n = e.inputEvent, a = e.inputTarget, i = t.isMoveableElement(a), o = !i && t.controlBox.contains(a);
    if (!(!n || !a || e.isDrag || t.isMoveableElement(a) || o)) {
      var s = r.contains(a);
      it(t, "onClick", Et(t, e, {
        isDouble: e.isDouble,
        inputTarget: a,
        isTarget: r === a,
        moveableTarget: t.props.target,
        containsTarget: s
      }));
    }
  },
  dragGroupEnd: function(t, e) {
    var r = e.inputEvent, n = e.inputTarget;
    if (!(!r || !n || e.isDrag || t.isMoveableElement(n) || e.datas.inputTarget === n)) {
      var a = t.props.targets, i = a.indexOf(n), o = i > -1, s = !1;
      i === -1 && (i = Fe(a, function(l) {
        return l.contains(n);
      }), s = i > -1), it(t, "onClickGroup", Et(t, e, {
        isDouble: e.isDouble,
        targets: a,
        inputTarget: n,
        targetIndex: i,
        isTarget: o,
        containsTarget: s,
        moveableTarget: a[i]
      }));
    }
  },
  dragControlEnd: function(t, e) {
    this.dragEnd(t, e);
  },
  dragGroupControlEnd: function(t, e) {
    this.dragEnd(t, e);
  }
});
function yr(t) {
  var e = t.originalDatas.draggable;
  return e || (t.originalDatas.draggable = {}, e = t.originalDatas.draggable), I(I({}, t), { datas: e });
}
var yp = bn("edgeDraggable", {
  css: [
    `.edge.edgeDraggable.line {
cursor: move;
}`
  ],
  render: function(t, e) {
    var r = t.props, n = r.edgeDraggable;
    return n ? kl(e, "edgeDraggable", n, t.getState().renderPoses, r.zoom) : [];
  },
  dragCondition: function(t, e) {
    var r, n = t.props, a = (r = e.inputEvent) === null || r === void 0 ? void 0 : r.target;
    return !n.edgeDraggable || !a ? !1 : !n.draggable && Ut(a, pt("direction")) && Ut(a, pt("edge")) && Ut(a, pt("edgeDraggable"));
  },
  dragStart: function(t, e) {
    return ne.dragStart(t, yr(e));
  },
  drag: function(t, e) {
    return ne.drag(t, yr(e));
  },
  dragEnd: function(t, e) {
    return ne.dragEnd(t, yr(e));
  },
  dragGroupCondition: function(t, e) {
    var r, n = t.props, a = (r = e.inputEvent) === null || r === void 0 ? void 0 : r.target;
    return !n.edgeDraggable || !a ? !1 : !n.draggable && Ut(a, pt("direction")) && Ut(a, pt("line"));
  },
  dragGroupStart: function(t, e) {
    return ne.dragGroupStart(t, yr(e));
  },
  dragGroup: function(t, e) {
    return ne.dragGroup(t, yr(e));
  },
  dragGroupEnd: function(t, e) {
    return ne.dragGroupEnd(t, yr(e));
  },
  unset: function(t) {
    return ne.unset(t);
  }
}), wu = {
  name: "individualGroupable",
  props: [
    "individualGroupable",
    "individualGroupableProps"
  ],
  events: []
}, no = [
  mu,
  vu,
  wv,
  Fv,
  ne,
  yp,
  fi,
  Hv,
  Wv,
  av,
  Uv,
  Kv,
  jv,
  lp,
  sp,
  fp,
  ro,
  wu,
  mp,
  fu,
  yu
], bp = /* @__PURE__ */ no.reduce(function(t, e) {
  return (e.events || []).forEach(function(r) {
    Bs(t, r);
  }), t;
}, []), xp = /* @__PURE__ */ no.reduce(function(t, e) {
  return (e.props || []).forEach(function(r) {
    Bs(t, r);
  }), t;
}, []);
function cs(t, e) {
  var r = O(t, 3), n = r[0], a = r[1], i = r[2];
  return (n * e[0] + a * e[1] + i) / Math.sqrt(n * n + a * a);
}
function Hn(t, e) {
  var r = O(t, 2), n = r[0], a = r[1];
  return -n * e[0] - a * e[1];
}
function fs(t, e) {
  return Math.max.apply(Math, K([], O(t.map(function(r) {
    var n = O(r, 4), a = n[0], i = n[1], o = n[2], s = n[3];
    return Math.max(a[e], i[e], o[e], s[e]);
  })), !1));
}
function vs(t, e) {
  return Math.min.apply(Math, K([], O(t.map(function(r) {
    var n = O(r, 4), a = n[0], i = n[1], o = n[2], s = n[3];
    return Math.min(a[e], i[e], o[e], s[e]);
  })), !1));
}
function Cp(t, e) {
  var r, n, a, i = [0, 0], o = [0, 0], s = [0, 0], l = [0, 0], u = 0, d = 0;
  if (!t.length)
    return {
      pos1: i,
      pos2: o,
      pos3: s,
      pos4: l,
      minX: 0,
      minY: 0,
      maxX: 0,
      maxY: 0,
      width: u,
      height: d,
      rotation: e
    };
  var f = Ct(e, oe);
  if (f % 90) {
    var c = f / 180 * Math.PI, v = Math.tan(c), g = -1 / v, h = [li, Bo], m = [[0, 0], [0, 0]], b = [li, Bo], x = [[0, 0], [0, 0]];
    t.forEach(function(et) {
      et.forEach(function(J) {
        var nt = cs([-v, 1, 0], J), tt = cs([-g, 1, 0], J);
        h[0] > nt && (m[0] = J, h[0] = nt), h[1] < nt && (m[1] = J, h[1] = nt), b[0] > tt && (x[0] = J, b[0] = tt), b[1] < tt && (x[1] = J, b[1] = tt);
      });
    });
    var C = O(m, 2), w = C[0], M = C[1], S = O(x, 2), E = S[0], T = S[1], R = [-v, 1, Hn([-v, 1], w)], $ = [-v, 1, Hn([-v, 1], M)], _ = [-g, 1, Hn([-g, 1], E)], B = [-g, 1, Hn([-g, 1], T)];
    r = O([
      [R, _],
      [R, B],
      [$, _],
      [$, B]
    ].map(function(et) {
      var J = O(et, 2), nt = J[0], tt = J[1];
      return Ai(nt, tt)[0];
    }), 4), i = r[0], o = r[1], s = r[2], l = r[3], u = b[1] - b[0], d = h[1] - h[0];
  } else {
    var A = vs(t, 0), G = vs(t, 1), N = fs(t, 0), W = fs(t, 1);
    if (i = [A, G], o = [N, G], s = [A, W], l = [N, W], u = N - A, d = W - G, f % 180) {
      var X = [s, i, l, o];
      n = O(X, 4), i = n[0], o = n[1], s = n[2], l = n[3], u = W - G, d = N - A;
    }
  }
  if (f % 360 > 180) {
    var X = [l, s, o, i];
    a = O(X, 4), i = a[0], o = a[1], s = a[2], l = a[3];
  }
  var V = fr([i, o, s, l]), j = V.minX, U = V.minY, F = V.maxX, rt = V.maxY;
  return {
    pos1: i,
    pos2: o,
    pos3: s,
    pos4: l,
    width: u,
    height: d,
    minX: j,
    minY: U,
    maxX: F,
    maxY: rt,
    rotation: e
  };
}
function Su(t, e) {
  var r = e.map(function(n) {
    if (Xt(n)) {
      var a = Su(t, n), i = a.length;
      return i > 1 ? a : i === 1 ? a[0] : null;
    } else {
      var o = de(t, function(s) {
        var l = s.manager;
        return l.props.target === n;
      });
      return o ? (o.finded = !0, o.manager) : null;
    }
  }).filter(Boolean);
  return r.length === 1 && Xt(r[0]) ? r[0] : r;
}
var wp = /* @__PURE__ */ (function(t) {
  yn(e, t);
  function e() {
    var r = t !== null && t.apply(this, arguments) || this;
    return r.differ = new ul(), r.moveables = [], r.transformOrigin = "50% 50%", r.renderGroupRects = [], r._targetGroups = [], r._hasFirstTargets = !1, r;
  }
  return e.prototype.componentDidMount = function() {
    t.prototype.componentDidMount.call(this);
  }, e.prototype.checkUpdate = function() {
    this._isPropTargetChanged = !1, this.updateAbles();
  }, e.prototype.getTargets = function() {
    return this.props.targets;
  }, e.prototype.updateRect = function(r, n, a) {
    var i;
    a === void 0 && (a = !0);
    var o = this.state;
    if (!this.controlBox || o.isPersisted)
      return;
    Ir(!0), this.moveables.forEach(function(vt) {
      vt.updateRect(r, !1, !1);
    });
    var s = this.props, l = this.moveables, u = o.target || s.target, d = l.map(function(vt) {
      return { finded: !1, manager: vt };
    }), f = this.props.targetGroups || [], c = Su(d, f), v = s.useDefaultGroupRotate;
    c.push.apply(c, K([], O(d.filter(function(vt) {
      var xt = vt.finded;
      return !xt;
    }).map(function(vt) {
      var xt = vt.manager;
      return xt;
    })), !1));
    var g = [], h = !n || r !== "" && s.updateGroup, m = s.defaultGroupRotate || 0;
    if (!this._hasFirstTargets) {
      var b = (i = s.persistData) === null || i === void 0 ? void 0 : i.rotation;
      b != null && (m = b);
    }
    function x(vt, xt, Mt) {
      var Q = vt.map(function(Dt) {
        if (Xt(Dt)) {
          var mt = x(Dt, xt), Pt = [mt.pos1, mt.pos2, mt.pos3, mt.pos4];
          return g.push(mt), { poses: Pt, rotation: mt.rotation };
        } else
          return {
            poses: be(Dt.state),
            rotation: Dt.getRotation()
          };
      }), ut = Q.map(function(Dt) {
        var mt = Dt.rotation;
        return mt;
      }), Tt = 0, yt = ut[0], ct = ut.every(function(Dt) {
        return Math.abs(yt - Dt) < 0.1;
      });
      h ? Tt = !v && ct ? yt : m : Tt = !v && !Mt && ct ? yt : xt;
      var wt = Q.map(function(Dt) {
        var mt = Dt.poses;
        return mt;
      }), L = Cp(wt, Tt);
      return L;
    }
    var C = x(c, this.rotation, !0);
    h && (this.rotation = C.rotation, this.transformOrigin = s.defaultGroupOrigin || "50% 50%", this.scale = [1, 1]), this._targetGroups = f, this.renderGroupRects = g;
    var w = this.transformOrigin, M = this.rotation, S = this.scale, E = C.width, T = C.height, R = C.minX, $ = C.minY, _ = Lv([
      [0, 0],
      [E, 0],
      [0, T],
      [E, T]
    ], Ji(w, E, T), this.rotation / 180 * Math.PI), B = fr(_.result), A = B.minX, G = B.minY, N = " rotate(".concat(M, "deg)") + " scale(".concat(ae(S[0]), ", ").concat(ae(S[1]), ")"), W = "translate(".concat(-A, "px, ").concat(-G, "px)").concat(N);
    this.controlBox.style.transform = "translate3d(".concat(R, "px, ").concat($, "px, ").concat(this.props.translateZ || 0, ")"), u.style.cssText += "left:0px;top:0px;" + "transform-origin:".concat(w, ";") + "width:".concat(E, "px;height:").concat(T, "px;") + "transform: ".concat(W), o.width = E, o.height = T;
    var X = this.getContainer(), V = bi(this.controlBox, u, this.controlBox, this.getContainer(), this._rootContainer || X, []), j = [V.left, V.top], U = O(be(V), 4), F = U[0], rt = U[1], et = U[2], J = U[3], nt = fr([F, rt, et, J]), tt = [nt.minX, nt.minY], Z = ae(S[0] * S[1]);
    V.pos1 = gt(F, tt), V.pos2 = gt(rt, tt), V.pos3 = gt(et, tt), V.pos4 = gt(J, tt), V.left = R - V.left + tt[0], V.top = $ - V.top + tt[1], V.origin = gt($t(j, V.origin), tt), V.beforeOrigin = gt($t(j, V.beforeOrigin), tt), V.originalBeforeOrigin = $t(j, V.originalBeforeOrigin), V.transformOrigin = gt($t(j, V.transformOrigin), tt), u.style.transform = "translate(".concat(-A - tt[0], "px, ").concat(-G - tt[1], "px)") + N, Ir(), this.updateState(I(I({}, V), { posDelta: tt, direction: Z, beforeDirection: Z }), a);
  }, e.prototype.getRect = function() {
    return I(I({}, t.prototype.getRect.call(this)), { children: this.moveables.map(function(r) {
      return r.getRect();
    }) });
  }, e.prototype.triggerEvent = function(r, n, a) {
    if (a || r.indexOf("Group") > -1)
      return t.prototype.triggerEvent.call(this, r, n);
    this._emitter.trigger(r, n);
  }, e.prototype.getRequestChildStyles = function() {
    var r = this.getEnabledAbles().reduce(function(n, a) {
      var i, o, s = (o = (i = a.requestChildStyle) === null || i === void 0 ? void 0 : i.call(a)) !== null && o !== void 0 ? o : [];
      return K(K([], O(n), !1), O(s), !1);
    }, []);
    return r;
  }, e.prototype.getMoveables = function() {
    return K([], O(this.moveables), !1);
  }, e.prototype.updateAbles = function() {
    t.prototype.updateAbles.call(this, K(K([], O(this.props.ables), !1), [ro], !1), "Group");
  }, e.prototype._updateTargets = function() {
    t.prototype._updateTargets.call(this), this._originalDragTarget = this.props.dragTarget || this.areaElement, this._dragTarget = Ie(this._originalDragTarget, !0);
  }, e.prototype._updateEvents = function() {
    var r = this.state, n = this.props, a = this._prevDragTarget, i = n.dragTarget || this.areaElement, o = n.targets, s = this.differ.update(o), l = s.added, u = s.changed, d = s.removed, f = l.length || d.length;
    (f || this._prevOriginalDragTarget !== this._originalDragTarget) && (Dr(this, !1), Dr(this, !0), this.updateState({ gestos: {} })), a !== i && (r.target = null), r.target || (r.target = this.areaElement, this.controlBox.style.display = "block"), r.target && (this.targetGesto || (this.targetGesto = bu(this, this._dragTarget, "Group")), this.controlGesto || (this.controlGesto = xu(this, "GroupControl")));
    var c = !mi(r.container, n.container);
    c && (r.container = n.container), (c || f || this.transformOrigin !== (n.defaultGroupOrigin || "50% 50%") || u.length || o.length && !uu(this._targetGroups, n.targetGroups || [])) && (this.updateRect(), this._hasFirstTargets = !0), this._isPropTargetChanged = !!f;
  }, e.prototype._updateObserver = function() {
  }, e.defaultProps = I(I({}, _r.defaultProps), { transformOrigin: ["50%", "50%"], groupable: !0, dragArea: !0, keepRatio: !0, targets: [], defaultGroupRotate: 0, defaultGroupOrigin: "50% 50%" }), e;
})(_r), Sp = /* @__PURE__ */ (function(t) {
  yn(e, t);
  function e() {
    var r = t !== null && t.apply(this, arguments) || this;
    return r.moveables = [], r;
  }
  return e.prototype.render = function() {
    var r = this, n, a = this.props, i = a.cspNonce, o = a.cssStyled, s = a.persistData, l = a.targets || [], u = l.length, d = this.isUnmounted || !u, f = (n = s?.children) !== null && n !== void 0 ? n : [];
    return d && !u && f.length ? l = f.map(function() {
      return null;
    }) : d || (f = []), De(o, { cspNonce: i, ref: Ge(this, "controlBox"), className: pt("control-box") }, l.map(function(c, v) {
      var g, h, m = (h = (g = a.individualGroupableProps) === null || g === void 0 ? void 0 : g.call(a, c, v)) !== null && h !== void 0 ? h : {};
      return De(_r, I({ key: "moveable" + v, ref: ks(r, "moveables", v) }, a, m, { target: c, wrapperMoveable: r, isWrapperMounted: r.isMoveableMounted, persistData: f[v] }));
    }));
  }, e.prototype.componentDidMount = function() {
  }, e.prototype.componentDidUpdate = function() {
  }, e.prototype.getTargets = function() {
    return this.props.targets;
  }, e.prototype.updateRect = function(r, n, a) {
    a === void 0 && (a = !0), Ir(!0), this.moveables.forEach(function(i) {
      i.updateRect(r, n, a);
    }), Ir();
  }, e.prototype.getRect = function() {
    return I(I({}, t.prototype.getRect.call(this)), { children: this.moveables.map(function(r) {
      return r.getRect();
    }) });
  }, e.prototype.request = function(r, n, a) {
    n === void 0 && (n = {});
    var i = this.moveables.map(function(l) {
      return l.request(r, I(I({}, n), { isInstant: !1 }), !1);
    }), o = a || n.isInstant, s = {
      request: function(l) {
        return i.forEach(function(u) {
          return u.request(l);
        }), this;
      },
      requestEnd: function() {
        return i.forEach(function(l) {
          return l.requestEnd();
        }), this;
      }
    };
    return o ? s.request(n).requestEnd() : s;
  }, e.prototype.dragStart = function(r, n) {
    n === void 0 && (n = r.target);
    var a = n, i = de(this.moveables, function(o) {
      var s = o.getTargets()[0], l = o.getControlBoxElement(), u = o.getDragElement();
      return !s || !u ? !1 : u === a || u.contains(a) || u !== s && s === a || s.contains(a) || l === a || l.contains(a);
    });
    return i && i.dragStart(r, n), this;
  }, e.prototype.hitTest = function() {
    return 0;
  }, e.prototype.isInside = function() {
    return !1;
  }, e.prototype.isDragging = function() {
    return !1;
  }, e.prototype.getDragElement = function() {
    return null;
  }, e.prototype.getMoveables = function() {
    return K([], O(this.moveables), !1);
  }, e.prototype.updateRenderPoses = function() {
  }, e.prototype.checkUpdate = function() {
  }, e.prototype.triggerEvent = function() {
  }, e.prototype.updateAbles = function() {
  }, e.prototype._updateEvents = function() {
  }, e.prototype._updateObserver = function() {
  }, e;
})(_r);
function Du(t, e) {
  var r = [];
  return t.forEach(function(n) {
    if (n) {
      if (ue(n)) {
        e[n] && r.push.apply(r, K([], O(e[n]), !1));
        return;
      }
      Xt(n) ? r.push.apply(r, K([], O(Du(n, e)), !1)) : r.push(n);
    }
  }), r;
}
function Eu(t, e) {
  var r = [];
  return t.forEach(function(n) {
    if (n) {
      if (ue(n)) {
        e[n] && r.push.apply(r, K([], O(e[n]), !1));
        return;
      }
      Xt(n) ? r.push(Eu(n, e)) : r.push(n);
    }
  }), r;
}
function Pu(t, e) {
  return t.length !== e.length || t.some(function(r, n) {
    var a = e[n];
    return !r && !a ? !1 : r != a ? Xt(r) && Xt(a) ? Pu(r, a) : !0 : !1;
  });
}
var Dp = /* @__PURE__ */ (function(t) {
  yn(e, t);
  function e() {
    var r = t !== null && t.apply(this, arguments) || this;
    return r.refTargets = [], r.selectorMap = {}, r._differ = new ul(), r._elementTargets = [], r._tmpRefTargets = [], r._tmpSelectorMap = {}, r._onChangeTargets = null, r;
  }
  return e.makeStyled = function() {
    var r = {}, n = this.getTotalAbles();
    n.forEach(function(i) {
      var o = i.css;
      o && o.forEach(function(s) {
        r[s] = !0;
      });
    });
    var a = He(r).join(`
`);
    this.defaultStyled = vl("div", yd(Bi, lf + a));
  }, e.getTotalAbles = function() {
    return K([vu, ro, wu, fu], O(this.defaultAbles), !1);
  }, e.prototype.render = function() {
    var r, n = this.constructor;
    n.defaultStyled || n.makeStyled();
    var a = this.props, i = a.ables, o = a.props, s = qc(a, ["ables", "props"]), l = O(this._updateRefs(!0), 2), u = l[0], d = l[1], f = Du(u, d), c = f.length > 1, v = n.getTotalAbles(), g = K(K([], O(v), !1), O(i || []), !1), h = I(I(I({}, s), o || {}), { ables: g, cssStyled: n.defaultStyled, customStyledMap: n.customStyledMap });
    this._elementTargets = f;
    var m = null, b = this.moveable, x = s.persistData;
    if (x?.children && (c = !0), s.individualGroupable)
      return De(Sp, I({ key: "individual-group", ref: Ge(this, "moveable") }, h, { target: null, targets: f }));
    if (c) {
      var C = Eu(u, d);
      if (b && !b.props.groupable && !b.props.individualGroupable) {
        var w = b.props.target;
        w && f.indexOf(w) > -1 && (m = I({}, b.state));
      }
      return De(wp, I({ key: "group", ref: Ge(this, "moveable") }, h, (r = s.groupableProps) !== null && r !== void 0 ? r : {}, { target: null, targets: f, targetGroups: C, firstRenderState: m }));
    } else {
      var M = f[0];
      if (b && (b.props.groupable || b.props.individualGroupable)) {
        var S = b.moveables || [], E = de(S, function(T) {
          return T.props.target === M;
        });
        E && (m = I({}, E.state));
      }
      return De(_r, I({ key: "single", ref: Ge(this, "moveable") }, h, { target: M, firstRenderState: m }));
    }
  }, e.prototype.componentDidMount = function() {
    this._checkChangeTargets();
  }, e.prototype.componentDidUpdate = function() {
    this._checkChangeTargets();
  }, e.prototype.componentWillUnmount = function() {
    this.selectorMap = {}, this.refTargets = [];
  }, e.prototype.getTargets = function() {
    var r, n;
    return (n = (r = this.moveable) === null || r === void 0 ? void 0 : r.getTargets()) !== null && n !== void 0 ? n : [];
  }, e.prototype.updateSelectors = function() {
    this.selectorMap = {}, this._updateRefs(), this.forceUpdate();
  }, e.prototype.waitToChangeTarget = function() {
    var r = this, n;
    return this._onChangeTargets = function() {
      r._onChangeTargets = null, n();
    }, new Promise(function(a) {
      n = a;
    });
  }, e.prototype.waitToChangeTargets = function() {
    return this.waitToChangeTarget();
  }, e.prototype.getManager = function() {
    return this.moveable;
  }, e.prototype.getMoveables = function() {
    return this.moveable.getMoveables();
  }, e.prototype.getDragElement = function() {
    return this.moveable.getDragElement();
  }, e.prototype._updateRefs = function(r) {
    var n = this.refTargets, a = Zi(this.props.target || this.props.targets), i = typeof document < "u", o = Pu(n, a), s = this.selectorMap, l = {};
    return this.refTargets.forEach(function u(d) {
      if (ue(d)) {
        var f = s[d];
        f ? l[d] = s[d] : i && (o = !0, l[d] = [].slice.call(document.querySelectorAll(d)));
      } else Xt(d) && d.forEach(u);
    }), this._tmpRefTargets = a, this._tmpSelectorMap = l, [
      a,
      l,
      !r && o
    ];
  }, e.prototype._checkChangeTargets = function() {
    var r, n, a;
    this.refTargets = this._tmpRefTargets, this.selectorMap = this._tmpSelectorMap;
    var i = this._differ.update(this._elementTargets), o = i.added, s = i.removed, l = o.length || s.length;
    l && ((n = (r = this.props).onChangeTargets) === null || n === void 0 || n.call(r, {
      moveable: this.moveable,
      targets: this._elementTargets
    }), (a = this._onChangeTargets) === null || a === void 0 || a.call(this));
    var u = O(this._updateRefs(), 3), d = u[0], f = u[1], c = u[2];
    this.refTargets = d, this.selectorMap = f, c && this.forceUpdate();
  }, e.defaultAbles = [], e.customStyledMap = {}, e.defaultStyled = null, Uc([
    bd(bl)
  ], e.prototype, "moveable", void 0), e;
})(Ys), Ep = /* @__PURE__ */ (function(t) {
  yn(e, t);
  function e() {
    return t !== null && t.apply(this, arguments) || this;
  }
  return e.defaultAbles = no, e;
})(Dp), xi = function(t, e) {
  return xi = Object.setPrototypeOf || { __proto__: [] } instanceof Array && function(r, n) {
    r.__proto__ = n;
  } || function(r, n) {
    for (var a in n) Object.prototype.hasOwnProperty.call(n, a) && (r[a] = n[a]);
  }, xi(t, e);
};
function ao(t, e) {
  if (typeof e != "function" && e !== null)
    throw new TypeError("Class extends value " + String(e) + " is not a constructor or null");
  xi(t, e);
  function r() {
    this.constructor = t;
  }
  t.prototype = e === null ? Object.create(e) : (r.prototype = e.prototype, new r());
}
var cn = function() {
  return cn = Object.assign || function(e) {
    for (var r, n = 1, a = arguments.length; n < a; n++) {
      r = arguments[n];
      for (var i in r) Object.prototype.hasOwnProperty.call(r, i) && (e[i] = r[i]);
    }
    return e;
  }, cn.apply(this, arguments);
};
function Pp(t, e, r, n) {
  var a = arguments.length, i = a < 3 ? e : n === null ? n = Object.getOwnPropertyDescriptor(e, r) : n, o;
  if (typeof Reflect == "object" && typeof Reflect.decorate == "function") i = Reflect.decorate(t, e, r, n);
  else for (var s = t.length - 1; s >= 0; s--) (o = t[s]) && (i = (a < 3 ? o(i) : a > 3 ? o(e, r, i) : o(e, r)) || i);
  return a > 3 && i && Object.defineProperty(e, r, i), i;
}
var Mp = /* @__PURE__ */ (function(t) {
  ao(e, t);
  function e(n) {
    var a = t.call(this, n) || this;
    return a.state = {}, a.state = a.props, a;
  }
  var r = e.prototype;
  return r.render = function() {
    return De(Ep, cn({
      ref: Ge(this, "moveable")
    }, this.state));
  }, e;
})(Ti), Tp = xp, kp = bl, Rp = bp, $p = /* @__PURE__ */ (function(t) {
  ao(e, t);
  function e(n, a) {
    a === void 0 && (a = {});
    var i = t.call(this) || this;
    i.containerProvider = null, i.selfElement = null, i._warp = !1;
    var o = cn({}, a), s = {};
    Rp.forEach(function(d) {
      s[kd("on ".concat(d))] = function(f) {
        return i.trigger(d, f);
      };
    });
    var l;
    a.warpSelf ? (delete a.warpSelf, i._warp = !0, l = n) : (l = Br(n).createElement("div"), n.appendChild(l)), i.containerProvider = Ro(De(Mp, cn({
      ref: Ge(i, "innerMoveable")
    }, o, s)), l), i.selfElement = l;
    var u = o.target;
    return Xt(u) && u.length > 1 && i.updateRect(), i;
  }
  var r = e.prototype;
  return r.setState = function(n, a) {
    this.innerMoveable.setState(n, a);
  }, r.forceUpdate = function(n) {
    this.innerMoveable.forceUpdate(n);
  }, r.dragStart = function(n, a) {
    a === void 0 && (a = n.target);
    var i = this.innerMoveable;
    i.$_timer && this.forceUpdate(), this.getMoveable().dragStart(n, a);
  }, r.destroy = function() {
    var n, a = this.selfElement;
    Ro(null, a, this.containerProvider), this._warp || (n = a?.parentElement) === null || n === void 0 || n.removeChild(a), this.containerProvider = null, this.off(), this.selfElement = null, this.innerMoveable = null;
  }, r.getMoveable = function() {
    return this.innerMoveable.moveable;
  }, e = Pp([Co(kp, function(n, a) {
    n[a] || (n[a] = function() {
      for (var i = [], o = 0; o < arguments.length; o++)
        i[o] = arguments[o];
      var s = this.getMoveable();
      if (!(!s || !s[a]))
        return s[a].apply(s, i);
    });
  }), Co(Tp, function(n, a) {
    Object.defineProperty(n, a, {
      get: function() {
        return this.getMoveable().props[a];
      },
      set: function(i) {
        var o;
        this.setState((o = {}, o[a] = i, o));
      },
      enumerable: !0,
      configurable: !0
    });
  })], e), e;
})(ca), Ip = /* @__PURE__ */ (function(t) {
  ao(e, t);
  function e() {
    return t !== null && t.apply(this, arguments) || this;
  }
  return e;
})($p);
function Op() {
  const t = globalThis.LingXi;
  if (!t?.i18n) throw new Error("设计原型插件需要宿主 i18n：globalThis.LingXi.i18n 不可用");
  return t.i18n;
}
const ft = (t, e) => Op().t(t, e);
function Ap() {
  const e = globalThis.LingXi?.components?.LxSelect;
  if (!e) throw new Error("设计原型插件需要宿主 LxSelect：globalThis.LingXi.components 里没有");
  return e;
}
const ps = Ap(), _p = [
  {
    id: "landing",
    titleKey: "designPreview.templateLanding",
    descKey: "designPreview.templateLandingDesc",
    fileName: "landing-prototype.html",
    html: `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Landing Prototype</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; color: #18181b; background: #fafafa; line-height: 1.6; }
    .nav { display: flex; align-items: center; justify-content: space-between; padding: 18px 32px; background: #ffffff; border-bottom: 1px solid #e4e4e7; }
    .brand { font-weight: 700; font-size: 16px; letter-spacing: -0.02em; }
    .nav-links { display: flex; gap: 20px; font-size: 14px; color: #52525b; }
    .hero { max-width: 780px; margin: 56px auto 40px; padding: 0 24px; text-align: center; }
    .badge { display: inline-block; padding: 4px 12px; border-radius: 999px; background: #f4f4f5; color: #3f3f46; font-size: 12px; font-weight: 600; margin-bottom: 16px; }
    .hero h1 { font-size: 40px; line-height: 1.15; letter-spacing: -0.03em; margin-bottom: 16px; }
    .hero p { font-size: 16px; color: #52525b; max-width: 560px; margin: 0 auto 28px; }
    .cta-row { display: flex; justify-content: center; gap: 12px; }
    .btn-primary { padding: 11px 22px; border-radius: 10px; border: 0; background: #18181b; color: #ffffff; font-size: 14px; font-weight: 600; cursor: pointer; }
    .btn-secondary { padding: 11px 22px; border-radius: 10px; border: 1px solid #e4e4e7; background: #ffffff; color: #18181b; font-size: 14px; font-weight: 600; cursor: pointer; }
    .grid { max-width: 920px; margin: 0 auto 56px; padding: 0 24px; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; }
    .card { background: #ffffff; border: 1px solid #e4e4e7; border-radius: 14px; padding: 22px; }
    .card h3 { font-size: 15px; margin-bottom: 8px; }
    .card p { font-size: 13px; color: #71717a; }
  </style>
</head>
<body>
  <header class="nav">
    <div class="brand">LingXi Studio</div>
    <nav class="nav-links">
      <span>功能</span>
      <span>定价</span>
      <span>文档</span>
    </nav>
  </header>
  <main>
    <section class="hero">
      <span class="badge">AI-Native Design Workspace</span>
      <h1>用自然语言与画布，快速打磨产品原型</h1>
      <p>点击任意元素即可拖拽排版、微调样式，或直接选中组件让 AI 帮你完成重构与视觉升级。</p>
      <div class="cta-row">
        <button class="btn-primary">立即开始</button>
        <button class="btn-secondary">查看示例</button>
      </div>
    </section>
    <section class="grid">
      <article class="card">
        <h3>即时可视化编辑</h3>
        <p>选中组件直接调整字号、配色、圆角与间距，所见即所得。</p>
      </article>
      <article class="card">
        <h3>AI 局部精修</h3>
        <p>针对单个卡片或按钮发起对话指令，精准修改而不破坏全局。</p>
      </article>
      <article class="card">
        <h3>多端视口预览</h3>
        <p>一键切换桌面、平板与手机尺寸，快速验证响应式布局。</p>
      </article>
    </section>
  </main>
</body>
</html>`
  },
  {
    id: "dashboard",
    titleKey: "designPreview.templateDashboard",
    descKey: "designPreview.templateDashboardDesc",
    fileName: "dashboard-prototype.html",
    html: `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Dashboard Prototype</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #f4f4f5; color: #18181b; padding: 28px; }
    .header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24px; }
    .header h1 { font-size: 22px; font-weight: 700; }
    .header p { font-size: 13px; color: #71717a; }
    .action-btn { padding: 9px 16px; border-radius: 8px; border: 0; background: #18181b; color: #fff; font-size: 13px; font-weight: 600; }
    .metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; margin-bottom: 20px; }
    .metric-card { background: #fff; border: 1px solid #e4e4e7; border-radius: 12px; padding: 18px; }
    .metric-label { font-size: 12px; color: #71717a; margin-bottom: 6px; }
    .metric-value { font-size: 26px; font-weight: 700; letter-spacing: -0.02em; }
    .metric-delta { font-size: 12px; color: #059669; margin-top: 6px; font-weight: 600; }
    .panel { background: #fff; border: 1px solid #e4e4e7; border-radius: 12px; padding: 20px; }
    .panel h2 { font-size: 15px; margin-bottom: 14px; }
    .row { display: flex; justify-content: space-between; align-items: center; padding: 12px 0; border-top: 1px solid #f4f4f5; font-size: 13px; }
    .pill { padding: 3px 10px; border-radius: 999px; background: #f4f4f5; font-size: 12px; font-weight: 600; }
  </style>
</head>
<body>
  <div class="header">
    <div>
      <h1>运营概览看板</h1>
      <p>实时追踪核心转化、活跃用户与项目吞吐</p>
    </div>
    <button class="action-btn">导出报表</button>
  </div>
  <section class="metrics">
    <div class="metric-card">
      <div class="metric-label">周活跃用户</div>
      <div class="metric-value">24,890</div>
      <div class="metric-delta">+14.2% 较上周</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">任务完成率</div>
      <div class="metric-value">92.4%</div>
      <div class="metric-delta">+3.1% 较上周</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">平均响应耗时</div>
      <div class="metric-value">1.28s</div>
      <div class="metric-delta">-180ms 优化</div>
    </div>
  </section>
  <section class="panel">
    <h2>近期原型迭代</h2>
    <div class="row"><span>登录与工作区引导页</span><span class="pill">已定稿</span></div>
    <div class="row"><span>计费方案对比卡片</span><span class="pill">评审中</span></div>
    <div class="row"><span>移动端个人中心</span><span class="pill">草稿</span></div>
  </section>
</body>
</html>`
  },
  {
    id: "form",
    titleKey: "designPreview.templateForm",
    descKey: "designPreview.templateFormDesc",
    fileName: "form-prototype.html",
    html: `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Form Prototype</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #f4f4f5; color: #18181b; min-height: 100vh; display: flex; align-items: center; justify-content: center; padding: 24px; }
    .auth-card { width: 100%; max-width: 400px; background: #ffffff; border: 1px solid #e4e4e7; border-radius: 16px; padding: 28px; box-shadow: 0 12px 32px rgba(0, 0, 0, 0.06); }
    .auth-card h1 { font-size: 20px; font-weight: 700; margin-bottom: 6px; }
    .auth-card p { font-size: 13px; color: #71717a; margin-bottom: 22px; }
    .field { margin-bottom: 14px; }
    .field label { display: block; font-size: 12px; font-weight: 600; margin-bottom: 6px; color: #3f3f46; }
    .field input { width: 100%; padding: 10px 12px; border: 1px solid #d4d4d8; border-radius: 9px; font-size: 14px; }
    .submit-btn { width: 100%; margin-top: 8px; padding: 11px; border-radius: 9px; border: 0; background: #18181b; color: #ffffff; font-size: 14px; font-weight: 600; cursor: pointer; }
    .hint { text-align: center; font-size: 12px; color: #71717a; margin-top: 16px; }
  </style>
</head>
<body>
  <form class="auth-card">
    <h1>欢迎回来</h1>
    <p>登录你的设计工作区以继续编辑原型</p>
    <div class="field">
      <label>工作邮箱</label>
      <input type="email" placeholder="name@company.com" />
    </div>
    <div class="field">
      <label>密码</label>
      <input type="password" placeholder="••••••••" />
    </div>
    <button class="submit-btn" type="button">登录工作区</button>
    <div class="hint">还没有账号？联系管理员开通</div>
  </form>
</body>
</html>`
  },
  {
    id: "blank",
    titleKey: "designPreview.templateBlank",
    descKey: "designPreview.templateBlankDesc",
    fileName: "blank-canvas.html",
    html: `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Blank Canvas</title>
  <style>
    * { box-sizing: border-box; }
    body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; color: #18181b; background: #ffffff; margin: 0; padding: 36px; min-height: 100vh; }
    .canvas-starter { max-width: 680px; margin: 0 auto; padding: 32px; border: 1px dashed #d4d4d8; border-radius: 16px; }
    .canvas-starter h1 { margin: 0 0 10px; font-size: 26px; }
    .canvas-starter p { margin: 0; color: #71717a; font-size: 14px; line-height: 1.6; }
  </style>
</head>
<body>
  <section class="canvas-starter">
    <h1>空白设计画板</h1>
    <p>双击此处直接编辑文案，或使用上方「插入组件」与下方 AI 指令栏生成新的界面模块。</p>
  </section>
</body>
</html>`
  }
], Bp = [
  {
    id: "heading",
    labelKey: "designPreview.blockHeading",
    html: '<h2 style="font-size: 22px; font-weight: 700; margin: 12px 0; color: #18181b;">新标题模块</h2>'
  },
  {
    id: "text",
    labelKey: "designPreview.blockText",
    html: '<p style="font-size: 14px; line-height: 1.6; margin: 10px 0; color: #52525b;">双击即可编辑这段正文内容，支持在右侧或上方检查器中调整字号与颜色。</p>'
  },
  {
    id: "button",
    labelKey: "designPreview.blockButton",
    html: '<button type="button" style="padding: 10px 18px; border-radius: 8px; border: 0; background: #18181b; color: #ffffff; font-size: 13px; font-weight: 600; cursor: pointer; margin: 8px 0;">主要操作按钮</button>'
  },
  {
    id: "card",
    labelKey: "designPreview.blockCard",
    html: '<div style="padding: 20px; border-radius: 12px; border: 1px solid #e4e4e7; background: #ffffff; margin: 12px 0; box-shadow: 0 4px 12px rgba(0,0,0,0.04);"><h3 style="margin: 0 0 6px; font-size: 16px; font-weight: 600; color: #18181b;">卡片标题</h3><p style="margin: 0; font-size: 13px; color: #71717a;">卡片描述内容，可继续拖拽或选中局部调整。</p></div>'
  },
  {
    id: "divider",
    labelKey: "designPreview.blockDivider",
    html: '<hr style="border: 0; border-top: 1px solid #e4e4e7; margin: 18px 0;" />'
  }
], zp = [
  "优化视觉层次与留白",
  "改为现代极简暗黑风格",
  "增加卡片阴影与悬停交互",
  "优化移动端响应式排版"
], gs = "lx-design-animations", Mu = [
  { id: "none", labelKey: "designPreview.animNone", keyframeName: "", timing: "ease" },
  { id: "fade-in", labelKey: "designPreview.animFadeIn", keyframeName: "lx-fade-in", timing: "ease-out" },
  {
    id: "fade-in-out",
    labelKey: "designPreview.animFadeInOut",
    keyframeName: "lx-fade-in-out",
    timing: "ease-in-out"
  },
  { id: "zoom-in", labelKey: "designPreview.animZoomIn", keyframeName: "lx-zoom-in", timing: "cubic-bezier(0.16, 1, 0.3, 1)" },
  { id: "zoom-out", labelKey: "designPreview.animZoomOut", keyframeName: "lx-zoom-out", timing: "cubic-bezier(0.16, 1, 0.3, 1)" },
  { id: "drawer-left", labelKey: "designPreview.animDrawerLeft", keyframeName: "lx-drawer-left", timing: "cubic-bezier(0.16, 1, 0.3, 1)" },
  { id: "drawer-right", labelKey: "designPreview.animDrawerRight", keyframeName: "lx-drawer-right", timing: "cubic-bezier(0.16, 1, 0.3, 1)" },
  { id: "drawer-top", labelKey: "designPreview.animDrawerTop", keyframeName: "lx-drawer-top", timing: "cubic-bezier(0.16, 1, 0.3, 1)" },
  { id: "drawer-bottom", labelKey: "designPreview.animDrawerBottom", keyframeName: "lx-drawer-bottom", timing: "cubic-bezier(0.16, 1, 0.3, 1)" },
  { id: "bounce-in", labelKey: "designPreview.animBounceIn", keyframeName: "lx-bounce-in", timing: "cubic-bezier(0.34, 1.56, 0.64, 1)" }
], Gp = () => `
@keyframes lx-fade-in {
  from { opacity: 0; }
  to { opacity: 1; }
}
@keyframes lx-fade-in-out {
  0% { opacity: 0; }
  45% { opacity: 1; }
  75% { opacity: 0.2; }
  100% { opacity: 1; }
}
@keyframes lx-zoom-in {
  from { opacity: 0; transform: scale(0.88); }
  to { opacity: 1; transform: scale(1); }
}
@keyframes lx-zoom-out {
  from { opacity: 0; transform: scale(1.12); }
  to { opacity: 1; transform: scale(1); }
}
@keyframes lx-drawer-left {
  from { opacity: 0; transform: translateX(-36px); }
  to { opacity: 1; transform: translateX(0); }
}
@keyframes lx-drawer-right {
  from { opacity: 0; transform: translateX(36px); }
  to { opacity: 1; transform: translateX(0); }
}
@keyframes lx-drawer-top {
  from { opacity: 0; transform: translateY(-28px); }
  to { opacity: 1; transform: translateY(0); }
}
@keyframes lx-drawer-bottom {
  from { opacity: 0; transform: translateY(28px); }
  to { opacity: 1; transform: translateY(0); }
}
@keyframes lx-bounce-in {
  0% { opacity: 0; transform: scale(0.82); }
  65% { opacity: 1; transform: scale(1.04); }
  100% { opacity: 1; transform: scale(1); }
}
`.trim(), hs = (t, e = 400) => {
  const r = Mu.find((i) => i.id === t);
  if (!r || !r.keyframeName) return "none";
  const n = Math.max(100, Math.min(5e3, Math.round(e))), a = r.iterationCount || "1";
  return `${r.keyframeName} ${n}ms ${r.timing} 0ms ${a} backwards`;
}, io = (t) => typeof t.className == "string" ? t.className : t.className && typeof t.className.baseVal == "string" ? t.className.baseVal : t.getAttribute?.("class") || "", Pr = (t) => {
  const e = t.tagName.toLowerCase(), r = t.getAttribute?.("data-label")?.trim();
  if (r) return r;
  const n = t.id?.trim();
  if (n) return `${e}#${n}`;
  const a = io(t).split(/\s+/).map((i) => i.trim()).find((i) => i.length > 0 && !i.startsWith("moveable-"));
  return a ? `${e}.${a}` : e;
}, Jr = (t) => {
  const e = [];
  let r = t, n = 0;
  for (; r && n < 12; ) {
    n += 1;
    const a = r.tagName.toLowerCase();
    if (a === "html") break;
    const i = r.id?.trim();
    if (i) {
      e.unshift(`${a}#${i}`);
      break;
    }
    const o = io(r).split(/\s+/).map((s) => s.trim()).filter((s) => s.length > 0 && !s.startsWith("moveable-")).slice(0, 2);
    if (e.unshift(o.length > 0 ? `${a}.${o.join(".")}` : a), a === "body") break;
    r = r.parentElement;
  }
  return e.join(" > ");
}, Np = (t) => {
  const e = [];
  let r = t, n = 0;
  for (; r && n < 16; ) {
    n += 1;
    const a = r.tagName.toLowerCase();
    if (a === "html" || (e.unshift(r), a === "body")) break;
    r = r.parentElement;
  }
  return e.map((a, i) => ({
    tag: a.tagName.toLowerCase(),
    label: Pr(a),
    depth: i
  }));
}, Lp = /* @__PURE__ */ new Set(["script", "style", "link", "meta", "noscript", "template"]), Fp = (t) => {
  const e = t.tagName.toLowerCase();
  if (Lp.has(e)) return !0;
  const r = io(t).split(/\s+/).filter(Boolean);
  return !!(r.includes("moveable-control-box") || r.includes("moveable-line") || t.getAttribute?.("data-lx-hover-box") !== null && t.getAttribute?.("data-lx-hover-box") !== void 0);
}, Hp = (t, e = 200) => {
  const r = [], n = [];
  if (!t || !t.children) return { nodes: r, elements: n };
  const a = (i, o) => {
    if (!i.children || r.length >= e) return;
    const s = [];
    for (let l = 0; l < i.children.length; l++) {
      const u = i.children[l];
      u && !Fp(u) && s.push(u);
    }
    s.forEach((l, u) => {
      if (r.length >= e) return;
      const d = r.length;
      r.push({
        id: `outline-${d}`,
        tag: l.tagName.toLowerCase(),
        label: Pr(l),
        selector: Jr(l),
        depth: o,
        hidden: l.style?.display === "none",
        canMoveUp: u > 0,
        canMoveDown: u < s.length - 1
      }), n.push(l), a(l, o + 1);
    });
  };
  return a(t, 0), { nodes: r, elements: n };
}, ms = (t, e) => {
  const r = t.trim();
  return r.length <= e ? r : `${r.slice(0, e)}
<!-- ... truncated (${r.length} chars total) ... -->`;
}, ys = (t, e) => {
  const r = e.display || "block", n = {
    width: Math.round(t.width || 0),
    height: Math.round(t.height || 0),
    display: r
  };
  return e.position && e.position !== "static" && (n.position = e.position), r.includes("flex") && (e.flexDirection && (n.flexDirection = e.flexDirection), e.justifyContent && e.justifyContent !== "normal" && (n.justifyContent = e.justifyContent), e.alignItems && e.alignItems !== "normal" && (n.alignItems = e.alignItems)), r.includes("grid") && e.gridTemplateColumns && e.gridTemplateColumns !== "none" && (n.gridTemplateColumns = e.gridTemplateColumns), e.gap && e.gap !== "normal" && e.gap !== "0px" && (n.gap = e.gap), e.fontSize && (n.fontSize = e.fontSize), e.fontWeight && (n.fontWeight = e.fontWeight), e.color && (n.color = e.color), e.backgroundColor && e.backgroundColor !== "rgba(0, 0, 0, 0)" && e.backgroundColor !== "transparent" && (n.backgroundColor = e.backgroundColor), e.borderRadius && e.borderRadius !== "0px" && (n.borderRadius = e.borderRadius), e.padding && e.padding !== "0px" && (n.padding = e.padding), n;
}, Vp = (t) => {
  const e = [`size=${t.width}x${t.height}px`, `display=${t.display}`];
  return t.position && e.push(`position=${t.position}`), t.flexDirection && e.push(`flex-direction=${t.flexDirection}`), t.justifyContent && e.push(`justify=${t.justifyContent}`), t.alignItems && e.push(`align=${t.alignItems}`), t.gridTemplateColumns && e.push(`grid-cols=${t.gridTemplateColumns}`), t.gap && e.push(`gap=${t.gap}`), t.fontSize && e.push(`font=${t.fontSize}/${t.fontWeight || "400"}`), t.color && e.push(`color=${t.color}`), t.backgroundColor && e.push(`bg=${t.backgroundColor}`), t.borderRadius && e.push(`radius=${t.borderRadius}`), t.padding && e.push(`padding=${t.padding}`), e.join(", ");
}, Wp = (t) => {
  const e = t.instruction.trim(), n = [`请帮我优化设计原型「${t.fileName?.trim() || "当前设计原型"}」：`];
  return t.filePath && (n.push(`- 原型文件：\`${t.filePath}\`（画布会在文件写入后自动刷新）`), n.push("- 请先读取该文件，再用编辑文件工具直接修改它；保持单文件 HTML，样式与脚本内联，不要另建文件")), t.designTokens?.trim() && (n.push("- 设计系统规范（请优先复用以下变量/色板与排版令牌）："), n.push("```css"), n.push(t.designTokens.trim()), n.push("```")), t.selector && n.push(`- 目标组件选择器：\`${t.selector}\``), t.styleSummary && n.push(`- 当前计算布局与样式：${Vp(t.styleSummary)}`), n.push(`- 修改要求：${e}`), t.elementHtml?.trim() ? (n.push(""), n.push("选中组件当前 HTML："), n.push("```html"), n.push(ms(t.elementHtml, 1800)), n.push("```")) : t.fullHtml?.trim() && (n.push(""), n.push("当前画布 HTML："), n.push("```html"), n.push(ms(t.fullHtml, 2800)), n.push("```")), n.join(`
`);
}, Yp = (t) => {
  const r = [
    `请根据以下画布评论批量优化设计原型「${t.fileName?.trim() || "当前设计原型"}」：`,
    `- 原型文件：\`${t.filePath}\`（画布会在文件写入后自动刷新）`,
    "- 请先读取该文件，再用编辑文件工具逐条落实修改；保持单文件 HTML，样式与脚本内联，不要另建文件"
  ];
  return t.designTokens?.trim() && (r.push("- 设计系统规范："), r.push("```css"), r.push(t.designTokens.trim()), r.push("```")), r.push(""), r.push("待处理评论："), t.comments.forEach((n, a) => {
    r.push(`${a + 1}. [${n.elementLabel}] \`${n.selector}\`：${n.text}`);
  }), r.join(`
`);
}, bs = "lx-design-tweaks", Xp = (t) => {
  const e = /* @__PURE__ */ new Map(), r = /(--lx-tweak-[a-z0-9-]+)\s*:\s*([^;}\n]+);/gi;
  let n;
  for (; (n = r.exec(t)) !== null; ) {
    const a = n[1].trim(), i = n[2].trim(), o = a.replace(/^--lx-tweak-/, "").replace(/-/g, " ");
    let s = "text", l, u, d, f;
    if (/^#[0-9a-f]{3,8}$/i.test(i))
      s = "color";
    else {
      const c = i.match(/^(-?\d+(?:\.\d+)?)(px|rem|em|%)$/);
      c && (s = "length", u = Number(c[1]), l = c[2], d = 0, f = l === "px" ? Math.max(64, Math.ceil(u * 2)) : 100);
    }
    e.set(a, { name: a, label: o, value: i, kind: s, unit: l, numericValue: u, min: d, max: f });
  }
  return Array.from(e.values());
}, jp = (t, e) => {
  const r = Object.entries(e).filter(([a, i]) => a.startsWith("--lx-tweak-") && i.trim());
  for (const [a, i] of r)
    t.documentElement?.style.setProperty(a, i);
  if (!t.head) return;
  let n = t.getElementById(bs);
  if (r.length === 0) {
    n?.remove();
    return;
  }
  n || (n = t.createElement("style"), n.id = bs, t.head.appendChild(n)), n.textContent = `:root {
${r.map(([a, i]) => `  ${a}: ${i};`).join(`
`)}
}`;
}, qp = (t, e = 48) => t.replace(/\/\*[\s\S]*?\*\//g, "").split(/\r?\n/).map((a) => a.trim()).filter((a) => a.startsWith("--lx-")).slice(0, e).join(`
`), xs = (t) => {
  const e = t.replace(/\.html?$/i, "");
  return [1, 2, 3].map((r) => `${e}-v${r}.html`);
}, Up = (t) => {
  const r = [
    `请基于设计原型「${t.fileName?.trim() || "当前设计原型"}」（\`${t.filePath}\`）生成 3 个风格与布局各有侧重的备选方案：`,
    t.instruction?.trim() ? `- 设计方向要求：${t.instruction.trim()}` : "- 设计方向要求：在保留核心信息与功能的前提下，探索 3 种不同的视觉层次、配色或版式",
    ...t.variantPaths.map((n, a) => `- 方案 ${a + 1} 输出文件：\`${n}\``),
    "- 请先读取原文件，再用 write_file 分别写入以上 3 个单文件 HTML（样式与脚本内联，不要修改原文件）",
    "- 可在 `:root` 中声明 `--lx-tweak-*` 变量（如主色、圆角、间距），方便在画布里实时调参"
  ];
  return t.designTokens?.trim() && (r.push("- 设计系统规范："), r.push("```css"), r.push(t.designTokens.trim()), r.push("```")), r.join(`
`);
}, Kp = (t) => {
  const e = t.fileName?.trim() || "当前设计原型", r = t.framework === "vue" ? 'Vue 3 (`<script setup lang="ts">`) 单文件组件' : "React + TypeScript 函数组件";
  return [
    `请将设计原型「${e}」（\`${t.filePath}\`）交接转换为干净、可维护的 ${r}：`,
    "- 请先读取该 HTML 文件，拆解其中的结构、状态与交互逻辑",
    "- 保留原有视觉层次与响应式断点，输出完整组件代码（如项目中有对应目录可给出落盘建议）"
  ].join(`
`);
};
let sa = null;
function Zp(t) {
  sa = t;
}
function Tr() {
  if (!sa) throw new Error("设计原型插件还没激活：hostContext 取不到工作区能力");
  return sa;
}
function Jp() {
  sa = null;
}
let Cs = 0;
function oo(t) {
  return Cs += 1, `${t}-${Date.now()}-${Cs}`;
}
const Qp = ".lingxi/design/";
function Tu(t) {
  const e = (t || "design-prototype").replace(/\.html?$/i, "").replace(/[^\w\u4e00-\u9fa5.-]+/g, "-").replace(/^[.-]+/, "") || "design-prototype";
  return `${Qp}${e}.html`;
}
const ws = (t) => t.replace(/\r\n?/g, `
`);
function tg(t) {
  const e = ht(""), r = ht("unbound"), n = ht(""), a = ht("");
  let i, o = "";
  const s = oo("design-watch");
  qn(t.sessionId, (h, m) => {
    h !== m && (a.value = h != null && h !== "" ? String(h) : "");
  });
  const l = () => {
    const h = t.sessionId.value;
    return h != null && h !== "" ? String(h) : a.value;
  }, u = async (h) => {
    const m = l();
    if (m) return m;
    if (t.ensureSession) {
      const b = await t.ensureSession(h);
      if (b != null && b !== "")
        return a.value = String(b), a.value;
    }
    throw new Error("请先创建会话，再把设计原型交给 AI");
  }, d = () => {
    const h = Tr().workspace;
    if (!h) throw new Error("当前宿主未提供工作区能力（仅内置插件可用）");
    return h;
  }, f = async (h) => {
    if (i || !e.value) return;
    i = (await d().watchFile({ sessionId: h, path: e.value }, (b) => {
      const x = ws(b);
      x !== o && (o = x, t.onExternalChange(b), r.value = "saved");
    })).dispose;
  }, c = async (h, m) => {
    r.value = "saving", n.value = "";
    try {
      const b = await u(m);
      return e.value || (e.value = Tu(m)), await d().writeDesignDocument({ sessionId: b, path: e.value, content: h }), o = ws(h), r.value = "saved", await f(b), e.value;
    } catch (b) {
      throw r.value = "error", n.value = b instanceof Error ? b.message : "保存设计原型失败", b;
    }
  }, v = () => {
    e.value && r.value !== "saving" && (r.value = "dirty");
  }, g = () => {
    i?.(), i = void 0, o = "", e.value = "", a.value = "", r.value = "unbound", n.value = "";
  };
  return Es(() => {
    i?.(), i = void 0;
  }), { boundPath: e, status: r, error: n, activeSessionId: a, save: c, markDirty: v, unbind: g, watchKey: s };
}
const Ss = 30, Ds = 120, eg = {
  initial: "初始载入",
  manual: "手动保存",
  ai: "AI 更新",
  restore: "版本回退"
};
function rg(t, e) {
  const r = t.replace(/\r\n?/g, `
`).split(`
`), n = e.replace(/\r\n?/g, `
`).split(`
`), a = r.length > 600 || n.length > 600, i = r.slice(0, 600), o = n.slice(0, 600), s = i.length, l = o.length, u = Array.from({ length: s + 1 }, () => new Uint16Array(l + 1));
  for (let b = s - 1; b >= 0; b--)
    for (let x = l - 1; x >= 0; x--)
      u[b][x] = i[b] === o[x] ? u[b + 1][x + 1] + 1 : Math.max(u[b + 1][x], u[b][x + 1]);
  const d = [];
  let f = 0, c = 0, v = 0, g = 0;
  for (; f < s && c < l; )
    i[f] === o[c] ? (d.push({ kind: "ctx", text: i[f] }), f++, c++) : u[f + 1][c] >= u[f][c + 1] ? (d.push({ kind: "del", text: i[f] }), g++, f++) : (d.push({ kind: "add", text: o[c] }), v++, c++);
  for (; f < s; )
    d.push({ kind: "del", text: i[f++] }), g++;
  for (; c < l; )
    d.push({ kind: "add", text: o[c++] }), v++;
  const h = /* @__PURE__ */ new Set();
  d.forEach((b, x) => {
    b.kind !== "ctx" && (h.add(Math.max(0, x - 1)), h.add(x), h.add(Math.min(d.length - 1, x + 1)));
  });
  const m = d.filter((b, x) => h.has(x));
  return {
    added: v,
    removed: g,
    lines: m.slice(0, Ds),
    truncated: a || m.length > Ds
  };
}
function ng() {
  const t = ht([]);
  return { versions: t, recordVersion: (n, a, i) => {
    const o = n.trim();
    if (!o) return null;
    if (t.value[0]?.html === o) return t.value[0];
    const s = {
      id: oo("ver"),
      createdAt: Date.now(),
      source: a,
      label: i || eg[a],
      html: o,
      lineCount: o.split(`
`).length,
      charCount: o.length
    };
    return t.value.unshift(s), t.value.length > Ss && (t.value.length = Ss), s;
  }, clearVersions: () => {
    t.value = [];
  } };
}
function ag() {
  const t = ht([]), e = ht(!1), r = Ft(() => t.value.filter((l) => !l.resolved));
  return {
    comments: t,
    commentMode: e,
    unresolvedComments: r,
    addComment: (l, u, d) => {
      const f = d.trim(), c = l.trim();
      if (!f || !c) return null;
      const v = {
        id: oo("cmt"),
        selector: c,
        elementLabel: u.trim() || c,
        text: f,
        resolved: !1,
        createdAt: Date.now()
      };
      return t.value.push(v), v;
    },
    toggleResolve: (l) => {
      const u = t.value.find((d) => d.id === l);
      u && (u.resolved = !u.resolved);
    },
    removeComment: (l) => {
      t.value = t.value.filter((u) => u.id !== l);
    },
    resolveAll: () => {
      t.value.forEach((l) => {
        l.resolved = !0;
      });
    },
    clearComments: () => {
      t.value = [], e.value = !1;
    }
  };
}
const ig = ["onClick"], og = ["onClick"], sg = { class: "diff-sigil" }, lg = { class: "diff-text" }, ug = /* @__PURE__ */ Qe({
  __name: "DesignVersionPanel",
  props: {
    versions: {},
    currentHtml: {}
  },
  emits: ["close", "restore"],
  setup(t, { emit: e }) {
    const r = Ms();
    function n(d) {
      return r[`is${d.charAt(0).toUpperCase()}${d.slice(1)}`] ?? "";
    }
    const a = t, i = e, o = ht(null), s = Ft(() => {
      if (!o.value) return null;
      const d = a.versions.find((f) => f.id === o.value);
      return d ? rg(d.html, a.currentHtml) : null;
    }), l = (d) => {
      o.value = o.value === d ? null : d;
    }, u = (d) => {
      const f = new Date(d), c = String(f.getHours()).padStart(2, "0"), v = String(f.getMinutes()).padStart(2, "0"), g = String(f.getSeconds()).padStart(2, "0");
      return `${c}:${v}:${g}`;
    };
    return (d, f) => (at(), lt(
      "aside",
      {
        class: D([d.$style.designSideDrawer]),
        "aria-label": "版本历史"
      },
      [
        P(
          "header",
          {
            class: D([d.$style.drawerHeader])
          },
          [
            P(
              "div",
              {
                class: D([d.$style.drawerTitle])
              },
              [
                f[1] || (f[1] = P(
                  "span",
                  null,
                  "版本历史",
                  -1
                  /* CACHED */
                )),
                P(
                  "span",
                  {
                    class: D([d.$style.drawerCount])
                  },
                  st(t.versions.length),
                  3
                  /* TEXT, CLASS */
                )
              ],
              2
              /* CLASS */
            ),
            P(
              "button",
              {
                type: "button",
                class: D([d.$style.drawerCloseBtn]),
                title: "关闭",
                onClick: f[0] || (f[0] = (c) => i("close"))
              },
              "✕",
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        ),
        t.versions.length === 0 ? (at(), lt(
          "div",
          {
            key: 0,
            class: D([d.$style.drawerEmpty])
          },
          " 暂无版本记录。加载、保存或由 AI 更新画布后会自动生成快照。 ",
          2
          /* CLASS */
        )) : (at(), lt(
          "div",
          {
            key: 1,
            class: D([d.$style.drawerList])
          },
          [
            (at(!0), lt(
              le,
              null,
              Se(t.versions, (c, v) => (at(), lt(
                "div",
                {
                  key: c.id,
                  class: D([d.$style.versionCard])
                },
                [
                  P(
                    "div",
                    {
                      class: D([d.$style.versionCardHead])
                    },
                    [
                      P(
                        "span",
                        {
                          class: D([d.$style.versionBadge, n(c.source)])
                        },
                        st(c.label),
                        3
                        /* TEXT, CLASS */
                      ),
                      P(
                        "span",
                        {
                          class: D([d.$style.versionTime])
                        },
                        st(u(c.createdAt)),
                        3
                        /* TEXT, CLASS */
                      )
                    ],
                    2
                    /* CLASS */
                  ),
                  P(
                    "div",
                    {
                      class: D([d.$style.versionMeta])
                    },
                    [
                      P(
                        "span",
                        null,
                        st(v === 0 ? "最新快照" : `v${t.versions.length - v}`),
                        1
                        /* TEXT */
                      ),
                      P(
                        "span",
                        null,
                        st(c.lineCount) + " 行 · " + st(Math.max(1, Math.round(c.charCount / 1024))) + " KB",
                        1
                        /* TEXT */
                      )
                    ],
                    2
                    /* CLASS */
                  ),
                  P(
                    "div",
                    {
                      class: D([d.$style.versionActions])
                    },
                    [
                      P("button", {
                        type: "button",
                        class: D([d.$style.drawerMiniBtn, { [d.$style.isActive]: o.value === c.id }]),
                        onClick: (g) => l(c.id)
                      }, st(o.value === c.id ? "收起对比" : "对比当前"), 11, ig),
                      P("button", {
                        type: "button",
                        class: D([d.$style.drawerMiniBtn, d.$style.isPrimary]),
                        onClick: (g) => i("restore", c)
                      }, " 回退到此版本 ", 10, og)
                    ],
                    2
                    /* CLASS */
                  ),
                  o.value === c.id && s.value ? (at(), lt(
                    "div",
                    {
                      key: 0,
                      class: D([d.$style.versionDiffBox])
                    },
                    [
                      P(
                        "div",
                        {
                          class: D([d.$style.versionDiffSummary])
                        },
                        [
                          P(
                            "span",
                            {
                              class: D([d.$style.diffAdd])
                            },
                            "+" + st(s.value.added),
                            3
                            /* TEXT, CLASS */
                          ),
                          P(
                            "span",
                            {
                              class: D([d.$style.diffDel])
                            },
                            "-" + st(s.value.removed),
                            3
                            /* TEXT, CLASS */
                          ),
                          s.value.lines.length === 0 ? (at(), lt(
                            "span",
                            {
                              key: 0,
                              class: D([d.$style.diffSame])
                            },
                            "与当前画布一致",
                            2
                            /* CLASS */
                          )) : bt("v-if", !0)
                        ],
                        2
                        /* CLASS */
                      ),
                      s.value.lines.length > 0 ? (at(), lt(
                        "div",
                        {
                          key: 0,
                          class: D([d.$style.versionDiffLines])
                        },
                        [
                          (at(!0), lt(
                            le,
                            null,
                            Se(s.value.lines, (g, h) => (at(), lt(
                              "div",
                              {
                                key: h,
                                class: D([d.$style.versionDiffLine, n(g.kind)])
                              },
                              [
                                P(
                                  "span",
                                  sg,
                                  st(g.kind === "add" ? "+" : g.kind === "del" ? "-" : " "),
                                  1
                                  /* TEXT */
                                ),
                                P(
                                  "span",
                                  lg,
                                  st(g.text),
                                  1
                                  /* TEXT */
                                )
                              ],
                              2
                              /* CLASS */
                            ))),
                            128
                            /* KEYED_FRAGMENT */
                          )),
                          s.value.truncated ? (at(), lt(
                            "div",
                            {
                              key: 0,
                              class: D([d.$style.versionDiffTruncated])
                            },
                            "差异较多，已截断显示",
                            2
                            /* CLASS */
                          )) : bt("v-if", !0)
                        ],
                        2
                        /* CLASS */
                      )) : bt("v-if", !0)
                    ],
                    2
                    /* CLASS */
                  )) : bt("v-if", !0)
                ],
                2
                /* CLASS */
              ))),
              128
              /* KEYED_FRAGMENT */
            ))
          ],
          2
          /* CLASS */
        ))
      ],
      2
      /* CLASS */
    ));
  }
}), dg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-design-side-drawer-9VwOj", cg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-header-dA4L0", fg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-title-nmvnB", vg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-count-FD5-V", pg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-close-btn-WS-h-", gg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-empty-nV9JA", hg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-list-7qwoT", mg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-card-50B97", yg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-card-head-RVkVe", bg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-badge-7Vou8", xg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-ai-6pADq", Cg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-manual-iDNCn", wg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-restore-Bou11", Sg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-time-sMLNh", Dg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-meta-YAtp7", Eg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-actions-xVz1d", Pg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-drawer-mini-btn-7cH8-", Mg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-active-qiLKg", Tg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-primary-gwstV", kg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-diff-box-YHAWN", Rg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-diff-summary-YaYbb", $g = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-diff-add-NZR6F", Ig = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-diff-del-P3FyE", Og = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-diff-same-dWY-F", Ag = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-diff-lines-c7H-E", _g = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-diff-line-PG-ui", Bg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-add-tq-PG", zg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-is-del-aF181", Gg = "lx-DesignVersionPanel-vue-vue-type-style-index-0-lang-module-version-diff-truncated-3v-fC", Ng = {
  designSideDrawer: dg,
  drawerHeader: cg,
  drawerTitle: fg,
  drawerCount: vg,
  drawerCloseBtn: pg,
  drawerEmpty: gg,
  drawerList: hg,
  versionCard: mg,
  versionCardHead: yg,
  versionBadge: bg,
  isAi: xg,
  isManual: Cg,
  isRestore: wg,
  versionTime: Sg,
  versionMeta: Dg,
  versionActions: Eg,
  drawerMiniBtn: Pg,
  isActive: Mg,
  isPrimary: Tg,
  versionDiffBox: kg,
  versionDiffSummary: Rg,
  diffAdd: $g,
  diffDel: Ig,
  diffSame: Og,
  versionDiffLines: Ag,
  versionDiffLine: _g,
  isAdd: Bg,
  isDel: zg,
  versionDiffTruncated: Gg
}, Ve = (t, e) => {
  const r = t.__vccOpts || t;
  for (const [n, a] of e)
    r[n] = a;
  return r;
}, Lg = {
  $style: Ng
}, Fg = /* @__PURE__ */ Ve(ug, [["__cssModules", Lg]]), Hg = ["title"], Vg = ["disabled", "onKeydown"], Wg = ["disabled"], Yg = ["onClick"], Xg = ["title"], jg = ["title", "onClick"], qg = ["onClick"], Ug = ["disabled"], Kg = ["disabled"], Zg = /* @__PURE__ */ Qe({
  __name: "DesignCommentLayer",
  props: {
    comments: {},
    selectedLabel: {},
    selectedSelector: {},
    commentMode: { type: Boolean }
  },
  emits: ["close", "toggleMode", "addComment", "focusSelector", "toggleResolve", "removeComment", "resolveAll", "submitAll"],
  setup(t, { emit: e }) {
    const r = t, n = e, a = ht(""), i = Ft(() => r.comments.filter((s) => !s.resolved).length), o = () => {
      const s = a.value.trim();
      !s || !r.selectedSelector || (n("addComment", s), a.value = "");
    };
    return (s, l) => (at(), lt(
      "aside",
      {
        class: D([s.$style.designSideDrawer]),
        "aria-label": "画布评论"
      },
      [
        P(
          "header",
          {
            class: D([s.$style.drawerHeader])
          },
          [
            P(
              "div",
              {
                class: D([s.$style.drawerTitle])
              },
              [
                l[6] || (l[6] = P(
                  "span",
                  null,
                  "元素评论",
                  -1
                  /* CACHED */
                )),
                P(
                  "span",
                  {
                    class: D([s.$style.drawerCount])
                  },
                  st(i.value) + "/" + st(t.comments.length),
                  3
                  /* TEXT, CLASS */
                )
              ],
              2
              /* CLASS */
            ),
            P(
              "div",
              {
                class: D([s.$style.headerActions])
              },
              [
                P(
                  "button",
                  {
                    type: "button",
                    class: D([s.$style.modeChip, { [s.$style.isOn]: t.commentMode }]),
                    title: "快捷键 C：点击画布元素快速定位评论",
                    onClick: l[0] || (l[0] = (u) => n("toggleMode"))
                  },
                  st(t.commentMode ? "批注中 (C)" : "批注模式 (C)"),
                  3
                  /* TEXT, CLASS */
                ),
                P(
                  "button",
                  {
                    type: "button",
                    class: D([s.$style.drawerCloseBtn]),
                    title: "关闭",
                    onClick: l[1] || (l[1] = (u) => n("close"))
                  },
                  "✕",
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        ),
        P(
          "div",
          {
            class: D([s.$style.commentComposer])
          },
          [
            t.selectedSelector ? (at(), lt("div", {
              key: 0,
              class: D([s.$style.composerTarget]),
              title: t.selectedSelector
            }, " 目标：<" + st(t.selectedLabel) + "> ", 11, Hg)) : (at(), lt(
              "div",
              {
                key: 1,
                class: D([s.$style.composerHint])
              },
              " 点击画布内任意元素（或按 C 开启批注模式）以锚定评论 ",
              2
              /* CLASS */
            )),
            P(
              "div",
              {
                class: D([s.$style.composerRow])
              },
              [
                ze(P("input", {
                  "onUpdate:modelValue": l[2] || (l[2] = (u) => a.value = u),
                  type: "text",
                  class: D([s.$style.composerInput]),
                  disabled: !t.selectedSelector,
                  placeholder: "输入对当前元素的修改意见…",
                  onKeydown: Ts(Re(o, ["prevent"]), ["enter"])
                }, null, 42, Vg), [
                  [Wn, a.value]
                ]),
                P("button", {
                  type: "button",
                  class: D([s.$style.composerAddBtn]),
                  disabled: !t.selectedSelector || !a.value.trim(),
                  onClick: o
                }, " 添加 ", 10, Wg)
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        ),
        t.comments.length === 0 ? (at(), lt(
          "div",
          {
            key: 0,
            class: D([s.$style.drawerEmpty])
          },
          " 还没有评论。可以在多个元素上分别留批注，最后点下方「全部交给 AI」一次改完。 ",
          2
          /* CLASS */
        )) : (at(), lt(
          "div",
          {
            key: 1,
            class: D([s.$style.drawerList])
          },
          [
            (at(!0), lt(
              le,
              null,
              Se(t.comments, (u, d) => (at(), lt("div", {
                key: u.id,
                class: D([s.$style.commentCard, { [s.$style.isResolved]: u.resolved }]),
                onClick: (f) => n("focusSelector", u.selector)
              }, [
                P(
                  "div",
                  {
                    class: D([s.$style.commentCardHead])
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([s.$style.commentPin])
                      },
                      "#" + st(d + 1),
                      3
                      /* TEXT, CLASS */
                    ),
                    P("span", {
                      class: D([s.$style.commentTarget]),
                      title: u.selector
                    }, "<" + st(u.elementLabel) + ">", 11, Xg),
                    P(
                      "div",
                      {
                        class: D([s.$style.commentCardOps]),
                        onClick: l[3] || (l[3] = Re(() => {
                        }, ["stop"]))
                      },
                      [
                        P("button", {
                          type: "button",
                          class: D([s.$style.opBtn]),
                          title: u.resolved ? "标为未解决" : "标为已解决",
                          onClick: (f) => n("toggleResolve", u.id)
                        }, st(u.resolved ? "↺" : "✓"), 11, jg),
                        P("button", {
                          type: "button",
                          class: D([s.$style.opBtn, s.$style.isDanger]),
                          title: "删除评论",
                          onClick: (f) => n("removeComment", u.id)
                        }, " ✕ ", 10, qg)
                      ],
                      2
                      /* CLASS */
                    )
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "div",
                  {
                    class: D([s.$style.commentText])
                  },
                  st(u.text),
                  3
                  /* TEXT, CLASS */
                )
              ], 10, Yg))),
              128
              /* KEYED_FRAGMENT */
            ))
          ],
          2
          /* CLASS */
        )),
        t.comments.length > 0 ? (at(), lt(
          "footer",
          {
            key: 2,
            class: D([s.$style.drawerFooter])
          },
          [
            P("button", {
              type: "button",
              class: D([s.$style.drawerMiniBtn]),
              disabled: i.value === 0,
              onClick: l[4] || (l[4] = (u) => n("resolveAll"))
            }, " 全部标为已解决 ", 10, Ug),
            P("button", {
              type: "button",
              class: D([s.$style.drawerMiniBtn, s.$style.isPrimary]),
              disabled: i.value === 0,
              onClick: l[5] || (l[5] = (u) => n("submitAll"))
            }, " 全部交给 AI (" + st(i.value) + ") ", 11, Kg)
          ],
          2
          /* CLASS */
        )) : bt("v-if", !0)
      ],
      2
      /* CLASS */
    ));
  }
}), Jg = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-design-side-drawer-9jKbe", Qg = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-header-QfReo", th = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-title-wVibk", eh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-count-4xLTI", rh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-header-actions-nvHum", nh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-mode-chip-0QNrS", ah = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-is-on-XaI9A", ih = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-close-btn-KOgoN", oh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-composer-qROLR", sh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-composer-target-c6n9U", lh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-composer-hint-Uj0dw", uh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-composer-row--xpbE", dh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-composer-input-xkckt", ch = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-composer-add-btn-tM0Ed", fh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-empty-2vf8Y", vh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-list-KiA9D", ph = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-card--BUAI", gh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-is-resolved-Mzldd", hh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-card-head-eVY8v", mh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-pin-wLTsz", yh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-target-Jm55H", bh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-card-ops-jXWjo", xh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-op-btn-sXkay", Ch = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-is-danger-M7UAN", wh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-comment-text-jF9qu", Sh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-footer-MIcyp", Dh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-drawer-mini-btn-lfIWW", Eh = "lx-DesignCommentLayer-vue-vue-type-style-index-0-lang-module-is-primary-WJoO3", Ph = {
  designSideDrawer: Jg,
  drawerHeader: Qg,
  drawerTitle: th,
  drawerCount: eh,
  headerActions: rh,
  modeChip: nh,
  isOn: ah,
  drawerCloseBtn: ih,
  commentComposer: oh,
  composerTarget: sh,
  composerHint: lh,
  composerRow: uh,
  composerInput: dh,
  composerAddBtn: ch,
  drawerEmpty: fh,
  drawerList: vh,
  commentCard: ph,
  isResolved: gh,
  commentCardHead: hh,
  commentPin: mh,
  commentTarget: yh,
  commentCardOps: bh,
  opBtn: xh,
  isDanger: Ch,
  commentText: wh,
  drawerFooter: Sh,
  drawerMiniBtn: Dh,
  isPrimary: Eh
}, Mh = {
  $style: Ph
}, Th = /* @__PURE__ */ Ve(Zg, [["__cssModules", Mh]]), kh = { class: "section-head" }, Rh = ["title"], $h = ["value", "onInput"], Ih = ["value", "onChange"], Oh = ["min", "max", "value", "onInput"], Ah = ["value", "onChange"], _h = { class: "section-head" }, Bh = ["checked"], zh = ["value"], Gh = /* @__PURE__ */ Qe({
  __name: "DesignTweakPanel",
  props: {
    tweakVars: {},
    tweakValues: {},
    injectProjectTokens: { type: Boolean },
    customTokens: {}
  },
  emits: ["close", "updateTweak", "update:injectProjectTokens", "update:customTokens", "askAiExposeTweaks"],
  setup(t, { emit: e }) {
    const r = e;
    return (n, a) => (at(), lt(
      "aside",
      {
        class: D([n.$style.designSideDrawer]),
        "aria-label": "调参与设计规范"
      },
      [
        P(
          "header",
          {
            class: D([n.$style.drawerHeader])
          },
          [
            P(
              "div",
              {
                class: D([n.$style.drawerTitle])
              },
              [...a[4] || (a[4] = [
                P(
                  "span",
                  null,
                  "调参与设计系统",
                  -1
                  /* CACHED */
                )
              ])],
              2
              /* CLASS */
            ),
            P(
              "button",
              {
                type: "button",
                class: D([n.$style.drawerCloseBtn]),
                title: "关闭",
                onClick: a[0] || (a[0] = (i) => r("close"))
              },
              "✕",
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        ),
        P(
          "div",
          {
            class: D([n.$style.drawerScroll])
          },
          [
            P(
              "section",
              {
                class: D([n.$style.panelSection])
              },
              [
                P("div", kh, [
                  P(
                    "span",
                    {
                      class: D([n.$style.sectionTitle])
                    },
                    "实时调参 (--lx-tweak-*)",
                    2
                    /* CLASS */
                  )
                ]),
                t.tweakVars.length === 0 ? (at(), lt(
                  "div",
                  {
                    key: 0,
                    class: D([n.$style.tweakEmpty])
                  },
                  [
                    a[5] || (a[5] = P(
                      "p",
                      null,
                      [
                        xo("当前原型尚未声明 "),
                        P("code", null, "--lx-tweak-*"),
                        xo(" CSS 变量。")
                      ],
                      -1
                      /* CACHED */
                    )),
                    P(
                      "button",
                      {
                        type: "button",
                        class: D([n.$style.drawerMiniBtn, n.$style.isPrimary]),
                        onClick: a[1] || (a[1] = (i) => r("askAiExposeTweaks"))
                      },
                      " 让 AI 暴露可调参数 ",
                      2
                      /* CLASS */
                    )
                  ],
                  2
                  /* CLASS */
                )) : (at(), lt(
                  "div",
                  {
                    key: 1,
                    class: D([n.$style.tweakList])
                  },
                  [
                    (at(!0), lt(
                      le,
                      null,
                      Se(t.tweakVars, (i) => (at(), lt(
                        "div",
                        {
                          key: i.name,
                          class: D([n.$style.tweakRow])
                        },
                        [
                          P(
                            "div",
                            {
                              class: D([n.$style.tweakLabelRow])
                            },
                            [
                              P("span", {
                                class: D([n.$style.tweakLabel]),
                                title: i.name
                              }, st(i.label), 11, Rh),
                              P(
                                "span",
                                {
                                  class: D([n.$style.tweakVal])
                                },
                                st(t.tweakValues[i.name] ?? i.value),
                                3
                                /* TEXT, CLASS */
                              )
                            ],
                            2
                            /* CLASS */
                          ),
                          i.kind === "color" ? (at(), lt(
                            "div",
                            {
                              key: 0,
                              class: D([n.$style.tweakControl])
                            },
                            [
                              P("input", {
                                type: "color",
                                class: D([n.$style.tweakColor]),
                                value: t.tweakValues[i.name] ?? i.value,
                                onInput: (o) => r("updateTweak", i.name, o.target.value)
                              }, null, 42, $h),
                              P("input", {
                                type: "text",
                                class: D([n.$style.tweakTextInput]),
                                value: t.tweakValues[i.name] ?? i.value,
                                onChange: (o) => r("updateTweak", i.name, o.target.value)
                              }, null, 42, Ih)
                            ],
                            2
                            /* CLASS */
                          )) : i.kind === "length" ? (at(), lt(
                            "div",
                            {
                              key: 1,
                              class: D([n.$style.tweakControl])
                            },
                            [
                              P("input", {
                                type: "range",
                                class: D([n.$style.tweakRange]),
                                min: i.min ?? 0,
                                max: i.max ?? 100,
                                value: parseFloat(t.tweakValues[i.name] ?? i.value) || 0,
                                onInput: (o) => r("updateTweak", i.name, `${o.target.value}${i.unit || "px"}`)
                              }, null, 42, Oh)
                            ],
                            2
                            /* CLASS */
                          )) : (at(), lt(
                            "div",
                            {
                              key: 2,
                              class: D([n.$style.tweakControl])
                            },
                            [
                              P("input", {
                                type: "text",
                                class: D([n.$style.tweakTextInput]),
                                value: t.tweakValues[i.name] ?? i.value,
                                onChange: (o) => r("updateTweak", i.name, o.target.value)
                              }, null, 42, Ah)
                            ],
                            2
                            /* CLASS */
                          ))
                        ],
                        2
                        /* CLASS */
                      ))),
                      128
                      /* KEYED_FRAGMENT */
                    ))
                  ],
                  2
                  /* CLASS */
                ))
              ],
              2
              /* CLASS */
            ),
            P(
              "section",
              {
                class: D([n.$style.panelSection])
              },
              [
                P("div", _h, [
                  P(
                    "span",
                    {
                      class: D([n.$style.sectionTitle])
                    },
                    "设计系统注入",
                    2
                    /* CLASS */
                  )
                ]),
                P(
                  "label",
                  {
                    class: D([n.$style.tokenToggle])
                  },
                  [
                    P("input", {
                      type: "checkbox",
                      checked: t.injectProjectTokens,
                      onChange: a[2] || (a[2] = (i) => r("update:injectProjectTokens", i.target.checked))
                    }, null, 40, Bh),
                    a[6] || (a[6] = P(
                      "span",
                      null,
                      "发给 AI 时自动套用项目令牌 (tokens.css)",
                      -1
                      /* CACHED */
                    ))
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "label",
                  {
                    class: D([n.$style.tokenNotesLabel])
                  },
                  [
                    a[7] || (a[7] = P(
                      "span",
                      null,
                      "自定义品牌规范 / 色板（可选）",
                      -1
                      /* CACHED */
                    )),
                    P("textarea", {
                      class: D([n.$style.tokenNotesInput]),
                      rows: "4",
                      value: t.customTokens,
                      placeholder: "例如：主色 #0F766E，圆角 12px，字体 Noto Sans SC，卡片留白宽松…",
                      onInput: a[3] || (a[3] = (i) => r("update:customTokens", i.target.value))
                    }, null, 42, zh)
                  ],
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )
      ],
      2
      /* CLASS */
    ));
  }
}), Nh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-design-side-drawer-DE5Qt", Lh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-drawer-header-KJWOt", Fh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-drawer-title-Fu3Tc", Hh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-drawer-close-btn-UKNMH", Vh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-drawer-scroll-Wz7YY", Wh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-panel-section-qFSNo", Yh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-section-title-ovlGD", Xh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-empty-NMale", jh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-list-1twdv", qh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-row-YUyww", Uh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-label-row-gYK4C", Kh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-label-hz-gw", Zh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-val-cwBqk", Jh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-control-csfSZ", Qh = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-color-dfqDy", t0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-range-ing6Y", e0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-tweak-text-input-XbUOO", r0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-token-toggle-tQHeY", n0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-token-notes-label-bJJv2", a0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-token-notes-input-Ib18A", i0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-drawer-mini-btn-kLe9n", o0 = "lx-DesignTweakPanel-vue-vue-type-style-index-0-lang-module-is-primary-nHWdU", s0 = {
  designSideDrawer: Nh,
  drawerHeader: Lh,
  drawerTitle: Fh,
  drawerCloseBtn: Hh,
  drawerScroll: Vh,
  panelSection: Wh,
  sectionTitle: Yh,
  tweakEmpty: Xh,
  tweakList: jh,
  tweakRow: qh,
  tweakLabelRow: Uh,
  tweakLabel: Kh,
  tweakVal: Zh,
  tweakControl: Jh,
  tweakColor: Qh,
  tweakRange: t0,
  tweakTextInput: e0,
  tokenToggle: r0,
  tokenNotesLabel: n0,
  tokenNotesInput: a0,
  drawerMiniBtn: i0,
  isPrimary: o0
}, l0 = {
  $style: s0
}, u0 = /* @__PURE__ */ Ve(Gh, [["__cssModules", l0]]), d0 = ["title"], c0 = ["srcdoc", "title"], f0 = ["disabled", "onClick"], v0 = /* @__PURE__ */ Qe({
  __name: "DesignVariantsModal",
  props: {
    visible: { type: Boolean },
    variantPaths: {},
    sessionId: {}
  },
  emits: ["close", "pick", "generate"],
  setup(t, { emit: e }) {
    const r = t, n = e, a = ht([]), i = async () => {
      const o = r.variantPaths;
      a.value = o.map((l, u) => ({
        path: l,
        label: `方案 ${u + 1}`,
        html: "",
        loading: !0,
        error: ""
      }));
      const s = r.sessionId != null ? String(r.sessionId) : "";
      if (!s) {
        a.value.forEach((l) => {
          l.loading = !1, l.error = "当前尚未关联会话，点击右上角「让 AI 生成 3 个方案」将自动创建会话并生成";
        });
        return;
      }
      await Promise.all(
        a.value.map(async (l) => {
          try {
            const u = await Tr().workspace.watchFile(
              { sessionId: s, path: l.path },
              () => {
              }
            );
            u.dispose(), l.html = u.content;
          } catch (u) {
            l.error = u instanceof Error ? u.message : "读取失败";
          } finally {
            l.loading = !1;
          }
        })
      );
    };
    return qn(() => r.visible, (o) => {
      o && i();
    }), qn(() => r.sessionId, (o, s) => {
      r.visible && o && o !== s && i();
    }), Ps(() => {
      r.visible && i();
    }), (o, s) => t.visible ? (at(), lt(
      "div",
      {
        key: 0,
        class: D([o.$style.variantsModalBackdrop]),
        onClick: s[2] || (s[2] = Re((l) => n("close"), ["self"]))
      },
      [
        P(
          "div",
          {
            class: D([o.$style.variantsModal]),
            role: "dialog",
            "aria-label": "多方案并排对比"
          },
          [
            P(
              "header",
              {
                class: D([o.$style.variantsHeader])
              },
              [
                P("div", null, [
                  P(
                    "h3",
                    {
                      class: D([o.$style.variantsTitle])
                    },
                    "多方案并排对比",
                    2
                    /* CLASS */
                  ),
                  P(
                    "p",
                    {
                      class: D([o.$style.variantsSubtitle])
                    },
                    "从 3 个并行方案中挑选一个应用到主画布",
                    2
                    /* CLASS */
                  )
                ]),
                P(
                  "div",
                  {
                    class: D([o.$style.variantsHeaderActions])
                  },
                  [
                    P(
                      "button",
                      {
                        type: "button",
                        class: D([o.$style.vBtn]),
                        onClick: i
                      },
                      "刷新方案",
                      2
                      /* CLASS */
                    ),
                    P(
                      "button",
                      {
                        type: "button",
                        class: D([o.$style.vBtn, o.$style.isPrimary]),
                        onClick: s[0] || (s[0] = (l) => n("generate"))
                      },
                      "让 AI 生成 3 个方案",
                      2
                      /* CLASS */
                    ),
                    P(
                      "button",
                      {
                        type: "button",
                        class: D([o.$style.vClose]),
                        title: "关闭",
                        onClick: s[1] || (s[1] = (l) => n("close"))
                      },
                      "✕",
                      2
                      /* CLASS */
                    )
                  ],
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            ),
            P(
              "div",
              {
                class: D([o.$style.variantsGrid])
              },
              [
                (at(!0), lt(
                  le,
                  null,
                  Se(a.value, (l) => (at(), lt(
                    "div",
                    {
                      key: l.path,
                      class: D([o.$style.variantCard])
                    },
                    [
                      P(
                        "div",
                        {
                          class: D([o.$style.variantCardHead])
                        },
                        [
                          P(
                            "span",
                            {
                              class: D([o.$style.variantLabel])
                            },
                            st(l.label),
                            3
                            /* TEXT, CLASS */
                          ),
                          P("span", {
                            class: D([o.$style.variantPath]),
                            title: l.path
                          }, st(l.path.split("/").pop()), 11, d0)
                        ],
                        2
                        /* CLASS */
                      ),
                      P(
                        "div",
                        {
                          class: D([o.$style.variantPreviewBox])
                        },
                        [
                          l.loading ? (at(), lt(
                            "div",
                            {
                              key: 0,
                              class: D([o.$style.variantState])
                            },
                            "读取中…",
                            2
                            /* CLASS */
                          )) : l.error ? (at(), lt(
                            "div",
                            {
                              key: 1,
                              class: D([o.$style.variantState, "is-muted"])
                            },
                            " 尚未生成或无法读取（" + st(l.error) + "） ",
                            3
                            /* TEXT, CLASS */
                          )) : (at(), lt("iframe", {
                            key: 2,
                            class: D([o.$style.variantIframe]),
                            srcdoc: l.html,
                            sandbox: "allow-scripts",
                            title: l.label
                          }, null, 10, c0))
                        ],
                        2
                        /* CLASS */
                      ),
                      P(
                        "div",
                        {
                          class: D([o.$style.variantCardFoot])
                        },
                        [
                          P("button", {
                            type: "button",
                            class: D([o.$style.vBtn, o.$style.isPrimary, "w-full"]),
                            disabled: !l.html,
                            onClick: (u) => n("pick", { html: l.html, label: l.label })
                          }, " 选定并应用到主画布 ", 10, f0)
                        ],
                        2
                        /* CLASS */
                      )
                    ],
                    2
                    /* CLASS */
                  ))),
                  128
                  /* KEYED_FRAGMENT */
                ))
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )
      ],
      2
      /* CLASS */
    )) : bt("v-if", !0);
  }
}), p0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-modal-backdrop-wCwla", g0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-modal-D2XF4", h0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-header-TgPAM", m0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-title-L3mI2", y0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-subtitle-pR45v", b0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-header-actions-I0aBp", x0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-v-btn-5Xk1G", C0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-is-primary-3whUn", w0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-v-close-6Y09H", S0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variants-grid-uk1rX", D0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-card-1W8h8", E0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-card-head-7SQiS", P0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-label-V50d3", M0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-path-pi6mE", T0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-preview-box-MAJOJ", k0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-state-nw8rX", R0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-iframe-DyboI", $0 = "lx-DesignVariantsModal-vue-vue-type-style-index-0-lang-module-variant-card-foot-6LyPr", I0 = {
  variantsModalBackdrop: p0,
  variantsModal: g0,
  variantsHeader: h0,
  variantsTitle: m0,
  variantsSubtitle: y0,
  variantsHeaderActions: b0,
  vBtn: x0,
  isPrimary: C0,
  vClose: w0,
  variantsGrid: S0,
  variantCard: D0,
  variantCardHead: E0,
  variantLabel: P0,
  variantPath: M0,
  variantPreviewBox: T0,
  variantState: k0,
  variantIframe: R0,
  variantCardFoot: $0
}, O0 = {
  $style: I0
}, A0 = /* @__PURE__ */ Ve(v0, [["__cssModules", O0]]), _0 = ["onClick"], B0 = ["title"], z0 = ["disabled", "onClick"], G0 = ["disabled", "onClick"], N0 = ["title", "onClick"], L0 = ["onClick"], F0 = /* @__PURE__ */ Qe({
  __name: "DesignOutlinePanel",
  props: {
    nodes: {},
    selectedSelector: {}
  },
  emits: ["select", "move", "toggleVisibility", "remove", "close"],
  setup(t, { emit: e }) {
    const r = e;
    return (n, a) => (at(), lt(
      "aside",
      {
        class: D([n.$style.outlinePanel])
      },
      [
        P(
          "div",
          {
            class: D([n.$style.outlineHeader])
          },
          [
            P(
              "span",
              {
                class: D([n.$style.outlineTitle])
              },
              "DOM 层级 (" + st(t.nodes.length) + ")",
              3
              /* TEXT, CLASS */
            ),
            P(
              "button",
              {
                type: "button",
                class: D([n.$style.outlineClose]),
                title: "关闭",
                onClick: a[0] || (a[0] = (i) => r("close"))
              },
              "×",
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        ),
        t.nodes.length === 0 ? (at(), lt(
          "div",
          {
            key: 0,
            class: D([n.$style.outlineEmpty])
          },
          " 当前画布暂无可编辑节点 ",
          2
          /* CLASS */
        )) : (at(), lt(
          "div",
          {
            key: 1,
            class: D([n.$style.outlineList])
          },
          [
            (at(!0), lt(
              le,
              null,
              Se(t.nodes, (i, o) => (at(), lt("div", {
                key: i.id,
                class: D([n.$style.outlineRow, {
                  [n.$style.isSelected]: t.selectedSelector && i.selector === t.selectedSelector,
                  [n.$style.isHidden]: i.hidden
                }]),
                style: Vn({ paddingLeft: `${8 + Math.min(i.depth, 6) * 12}px` }),
                onClick: (s) => r("select", o)
              }, [
                P("span", {
                  class: D([n.$style.outlineLabel]),
                  title: i.selector
                }, st(i.label), 11, B0),
                P(
                  "div",
                  {
                    class: D([n.$style.outlineActions]),
                    onClick: a[1] || (a[1] = Re(() => {
                    }, ["stop"]))
                  },
                  [
                    P("button", {
                      type: "button",
                      class: D([n.$style.outlineActBtn]),
                      disabled: !i.canMoveUp,
                      title: "上移同级节点",
                      onClick: (s) => r("move", { index: o, direction: "up" })
                    }, " ↑ ", 10, z0),
                    P("button", {
                      type: "button",
                      class: D([n.$style.outlineActBtn]),
                      disabled: !i.canMoveDown,
                      title: "下移同级节点",
                      onClick: (s) => r("move", { index: o, direction: "down" })
                    }, " ↓ ", 10, G0),
                    P("button", {
                      type: "button",
                      class: D([n.$style.outlineActBtn]),
                      title: i.hidden ? "显示元素" : "隐藏元素",
                      onClick: (s) => r("toggleVisibility", o)
                    }, st(i.hidden ? "显" : "隐"), 11, N0),
                    P("button", {
                      type: "button",
                      class: D([n.$style.outlineActBtn, n.$style.isDanger]),
                      title: "删除元素",
                      onClick: (s) => r("remove", o)
                    }, " × ", 10, L0)
                  ],
                  2
                  /* CLASS */
                )
              ], 14, _0))),
              128
              /* KEYED_FRAGMENT */
            ))
          ],
          2
          /* CLASS */
        ))
      ],
      2
      /* CLASS */
    ));
  }
}), H0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-panel-94c2G", V0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-header-8hRy-", W0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-title-TYYSr", Y0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-close-rKykO", X0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-empty-vQbf6", j0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-list-QQ5y-", q0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-row-oiJmC", U0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-is-selected-p5wkG", K0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-is-hidden-O0zBB", Z0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-label-I-id8", J0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-actions-pAYcP", Q0 = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-outline-act-btn-b-AV-", tm = "lx-DesignOutlinePanel-vue-vue-type-style-index-0-lang-module-is-danger-3lHJw", em = {
  outlinePanel: H0,
  outlineHeader: V0,
  outlineTitle: W0,
  outlineClose: Y0,
  outlineEmpty: X0,
  outlineList: j0,
  outlineRow: q0,
  isSelected: U0,
  isHidden: K0,
  outlineLabel: Z0,
  outlineActions: J0,
  outlineActBtn: Q0,
  isDanger: tm
}, rm = {
  $style: em
}, nm = /* @__PURE__ */ Ve(F0, [["__cssModules", rm]]), am = {
  class: "sr-only",
  role: "status"
}, im = ["title"], om = ["aria-pressed", "title"], sm = ["aria-pressed", "title"], lm = ["aria-pressed", "title"], um = ["disabled", "title", "aria-label"], dm = ["disabled", "title", "aria-label"], cm = ["aria-expanded", "disabled"], fm = ["disabled", "aria-pressed"], vm = ["disabled", "aria-pressed"], pm = ["disabled", "aria-pressed"], gm = ["disabled", "aria-pressed"], hm = ["title"], mm = ["disabled", "aria-pressed"], ym = ["disabled", "aria-pressed"], bm = ["disabled", "aria-pressed"], xm = ["disabled"], Cm = ["title"], wm = ["aria-pressed"], Sm = ["aria-pressed"], Dm = ["aria-pressed"], Em = ["aria-pressed"], Pm = ["aria-expanded"], Mm = { class: "flex items-center gap-1.5" }, Tm = ["disabled", "value"], km = ["disabled", "title"], Rm = ["disabled"], $m = ["disabled"], Im = ["disabled"], Om = ["disabled"], Am = ["disabled"], _m = ["disabled"], Bm = { class: "flex items-center gap-1.5" }, zm = ["disabled", "value"], Gm = ["disabled"], Nm = ["disabled"], Lm = ["disabled"], Fm = { class: "flex items-center gap-1" }, Hm = ["disabled", "aria-pressed"], Vm = ["disabled", "aria-pressed"], Wm = ["disabled", "aria-pressed"], Ym = ["disabled", "aria-pressed"], Xm = { class: "flex items-center gap-1" }, jm = ["disabled", "aria-pressed"], qm = ["disabled", "aria-pressed"], Um = ["disabled", "aria-pressed"], Km = ["disabled", "aria-pressed"], Zm = { class: "flex items-center gap-1" }, Jm = ["disabled"], Qm = ["disabled", "value", "title"], ty = ["disabled", "aria-pressed"], ey = ["disabled", "aria-pressed"], ry = ["disabled", "aria-pressed"], ny = ["disabled"], ay = ["disabled", "aria-pressed"], iy = ["disabled", "aria-pressed", "title"], oy = ["disabled", "aria-pressed", "title"], sy = ["disabled", "aria-pressed", "title"], ly = { class: "flex items-center gap-1" }, uy = ["disabled", "aria-pressed"], dy = ["disabled", "aria-pressed"], cy = ["disabled", "aria-pressed"], fy = { class: "flex items-center gap-1" }, vy = ["disabled", "aria-pressed"], py = ["disabled", "aria-pressed"], gy = ["disabled", "aria-pressed"], hy = { class: "flex items-center gap-1 ml-1" }, my = ["disabled", "aria-pressed"], yy = ["disabled", "aria-pressed"], by = ["disabled", "aria-pressed"], xy = ["disabled", "aria-pressed"], Cy = {
  class: "flex items-center gap-1 ml-1",
  title: "子元素间距 gap"
}, wy = ["disabled", "aria-pressed"], Sy = ["disabled", "aria-pressed"], Dy = ["disabled", "aria-pressed"], Ey = ["disabled", "aria-pressed"], Py = ["disabled"], My = ["disabled", "title"], Ty = ["disabled", "title"], ky = ["disabled", "title"], Ry = ["disabled", "title"], $y = { class: "text-base font-bold mt-3" }, Iy = { class: "text-xs opacity-70 mt-1.5 text-center max-w-sm leading-relaxed" }, Oy = { class: "flex items-center gap-2 mt-4" }, Ay = ["onClick"], _y = ["srcdoc"], By = ["srcdoc"], zy = ["onClick"], Gy = ["placeholder"], Ny = ["disabled"], Ly = ["onClick"], Fy = ["placeholder"], Hy = ["disabled"], Vy = ["onClick"], Wy = 30, Yy = /* @__PURE__ */ Qe({
  __name: "DesignCanvasPreview",
  props: {
    active: { type: Boolean },
    initialContent: {},
    initialFileName: {},
    sessionId: {},
    ensureSession: { type: Function }
  },
  emits: ["sendToChat"],
  setup(t, { emit: e }) {
    let r = "";
    function n() {
      return r || (r = Tr().theme.getTokensCss()), r;
    }
    const a = t, i = e, o = ht(null), s = ht(null), l = ht(null), u = ht(null), d = ht(null), f = ht({}), c = ht({}), v = ht(null), g = ht(null);
    let h = null, m = null, b = [];
    const x = ht("design"), C = ht(!1), w = ht(""), M = ht("未选中元素（点击 iframe 内任意组件进行设计）"), S = ht(!1), E = ht(null), T = ht(!1), R = ht([]), $ = ht(""), _ = ht(!1), B = ht(!1), A = ht("100%"), G = ht(!1), N = ht(""), W = ht(1), X = ht(!1), V = ht(""), j = ht(!1), U = ht(""), F = ht(!0), rt = ht(!1), et = ht([]), J = ht([]);
    let nt = "";
    const tt = ht(!1), Z = ht("none"), vt = ht([]);
    let xt = [];
    const Mt = ht([]), Q = ht({}), ut = ht(!1), Tt = ht(""), yt = ht(!1), ct = ht(!1), wt = Ft(() => _.value && !C.value && x.value === "design"), L = Ft(() => wt.value && !!E.value), Dt = Ft(() => q.value.display.includes("flex")), mt = Ft(() => Dt.value || q.value.display.includes("grid")), Pt = ht(null);
    let Bt;
    const Jt = Ms();
    function jt(p) {
      return Jt[`is${p.charAt(0).toUpperCase()}${p.slice(1)}`] ?? "";
    }
    const Lt = Ft(() => jt(tt.value ? "agent" : Rt.status.value)), Ht = Ft(() => jt(Pt.value?.kind ?? "")), fe = () => {
      Bt !== void 0 && (window.clearTimeout(Bt), Bt = void 0), Pt.value = null;
    }, Zt = (p, y = "info", k = 3200) => {
      fe(), Pt.value = { kind: y, message: p }, Bt = window.setTimeout(() => {
        Bt = void 0, Pt.value = null;
      }, k);
    }, wn = [
      "--file-bg",
      "--file-muted",
      "--file-line",
      "--file-tab",
      "--file-ink",
      "--file-ink-hover",
      "--file-ink-contrast",
      "--file-focus"
    ], Fr = () => {
      const p = o.value;
      if (!p) return {};
      const y = window.getComputedStyle(p), k = {
        color: y.color
      };
      for (const H of wn) {
        const dt = y.getPropertyValue(H).trim();
        dt && (k[H] = dt);
      }
      return k;
    }, pe = () => {
      j.value = !1, ct.value = !1;
    }, hr = () => {
      if (!wt.value) return;
      if (j.value) {
        j.value = !1;
        return;
      }
      ct.value = !1;
      const p = s.value?.getBoundingClientRect();
      if (!p) return;
      const y = 140, k = Math.max(8, Math.min(p.left, window.innerWidth - y - 8));
      f.value = {
        ...Fr(),
        position: "fixed",
        top: `${Math.round(p.bottom + 4)}px`,
        left: `${Math.round(k)}px`,
        minWidth: `${y}px`,
        maxHeight: `${Math.max(120, Math.round(window.innerHeight - p.bottom - 12))}px`,
        zIndex: "950"
      }, j.value = !0;
    }, Hr = () => {
      if (!_.value) return;
      if (ct.value) {
        ct.value = !1;
        return;
      }
      j.value = !1;
      const p = l.value?.getBoundingClientRect();
      if (!p) return;
      const y = 176, k = Math.max(8, window.innerWidth - y - 8), H = Math.max(8, Math.min(p.right - y, k));
      c.value = {
        ...Fr(),
        position: "fixed",
        top: `${Math.round(p.bottom + 4)}px`,
        left: `${Math.round(H)}px`,
        minWidth: `${y}px`,
        maxHeight: `${Math.max(120, Math.round(window.innerHeight - p.bottom - 12))}px`,
        zIndex: "950"
      }, ct.value = !0;
    }, Sn = (p) => {
      if (!j.value && !ct.value) return;
      const y = p.target;
      if (!y) {
        pe();
        return;
      }
      s.value?.contains(y) || l.value?.contains(y) || u.value?.contains(y) || d.value?.contains(y) || pe();
    }, ge = ng(), zt = ag(), We = () => {
      const p = v.value?.contentDocument?.body;
      if (!p) {
        vt.value = [], xt = [];
        return;
      }
      const y = Hp(p);
      vt.value = y.nodes, xt = y.elements;
    }, Dn = () => {
      !G.value || !_.value || (N.value = C.value ? w.value : Ye());
    }, Ca = () => {
      G.value = !G.value, G.value && Dn();
    }, er = (p) => {
      G.value = !1, A.value = p;
    }, kt = (p) => {
      if (Z.value === p) {
        Z.value = "none", zt.commentMode.value = !1;
        return;
      }
      Z.value = p, zt.commentMode.value = p === "comments", p === "outline" && We();
    }, Rt = tg({
      sessionId: Ft(() => a.sessionId),
      ensureSession: a.ensureSession,
      onExternalChange: (p) => {
        nt = E.value ? Jr(E.value) : "", Te(p, $.value || "design-prototype.html", !0), ge.recordVersion(p, "ai"), Z.value === "outline" && Ce(We), G.value && (N.value = p), tt.value = !0, setTimeout(() => {
          tt.value = !1;
        }, 2400);
      }
    }), En = Ft(() => a.sessionId || Rt.activeSessionId.value || null), Pn = Ft(() => {
      if (tt.value) return "AI 已更新";
      switch (Rt.status.value) {
        case "saving":
          return "保存中…";
        case "dirty":
          return "未保存";
        case "error":
          return "保存失败";
        case "saved":
          return "已同步";
        default:
          return "未落盘";
      }
    }), wa = Ft(() => Rt.error.value ? Rt.error.value : Rt.boundPath.value ? Rt.boundPath.value : "尚未保存到工作区 .lingxi/design/"), Vr = Ft(() => Pt.value ? Pt.value.message : tt.value ? "AI 已更新画布" : ""), Sa = (p) => {
      const y = p.body.cloneNode(!0);
      return y.querySelectorAll(".moveable-control-box, [data-lx-hover-box]").forEach((k) => k.remove()), y;
    }, Ye = () => {
      const p = v.value?.contentDocument;
      if (!p) return "";
      const y = p.documentElement.cloneNode(!0);
      return y.querySelectorAll(".moveable-control-box, [data-lx-hover-box]").forEach((k) => k.remove()), `<!DOCTYPE html>
${y.outerHTML}`;
    }, re = () => {
      const p = v.value?.contentDocument;
      if (!p?.body) return;
      const y = Sa(p);
      et.value.push(y.innerHTML), et.value.length > Wy && et.value.shift(), J.value = [], Rt.markDirty(), Z.value === "outline" && Ce(We), G.value && Ce(Dn);
    }, rr = (p) => {
      E.value = null, S.value = !1, R.value = [], b = [], M.value = p || ft("designPreview.modeDesignHint") || "点击组件可选中拖拽、调整尺寸、改样式与删除", h && (h.target = [], h.updateRect());
    }, lo = () => {
      if (et.value.length === 0) return;
      const p = v.value?.contentDocument;
      if (!p?.body) return;
      const y = Sa(p);
      J.value.push(y.innerHTML);
      const k = et.value.pop();
      p.body.innerHTML = k, rr(), Yr(p);
    }, Da = () => {
      if (J.value.length === 0) return;
      const p = v.value?.contentDocument;
      if (!p?.body) return;
      const y = Sa(p);
      et.value.push(y.innerHTML);
      const k = J.value.pop();
      p.body.innerHTML = k, rr(), Yr(p);
    }, Wr = (p) => {
      pe(), C.value = !1, x.value !== p && (x.value = p, p === "interactive" ? (nr(), rr(ft("designPreview.modeInteractiveHint") || "交互模式：支持正常点击、输入与网页原生交互")) : M.value = _.value ? ft("designPreview.modeDesignHint") || "点击组件可选中拖拽、调整尺寸、改样式与删除" : "请先选择 HTML 文件");
    }, $u = () => {
      _.value && (pe(), C.value ? C.value = !1 : (w.value = Ye(), C.value = !0));
    }, Iu = () => {
      w.value.trim() && (Te(w.value, $.value || "design-prototype.html", !0), Rt.markDirty(), C.value = !1);
    }, q = ht({
      color: "#000000",
      backgroundColor: "#ffffff",
      borderRadius: 0,
      fontSize: 14,
      fontWeight: "400",
      textAlign: "left",
      padding: 0,
      opacity: 1,
      boxShadow: "none",
      display: "block",
      flexDirection: "row",
      justifyContent: "flex-start",
      alignItems: "stretch",
      gap: 0,
      animationPreset: "none",
      animationDuration: 400
    }), uo = (p) => {
      if (!p || p === "transparent" || p.startsWith("rgba(0, 0, 0, 0)")) return "#ffffff";
      if (p.startsWith("#")) return p;
      const y = p.match(/\d+/g);
      if (!y || y.length < 3) return "#ffffff";
      const k = parseInt(y[0], 10).toString(16).padStart(2, "0"), H = parseInt(y[1], 10).toString(16).padStart(2, "0"), dt = parseInt(y[2], 10).toString(16).padStart(2, "0");
      return `#${k}${H}${dt}`;
    }, Ou = (p) => {
      E.value = p;
      const H = (v.value?.contentDocument?.defaultView || window).getComputedStyle(p), dt = p.getAttribute("data-lx-animation"), It = Number(p.getAttribute("data-lx-animation-duration"));
      q.value = {
        color: uo(H.color),
        backgroundColor: uo(H.backgroundColor),
        borderRadius: parseInt(H.borderRadius, 10) || 0,
        fontSize: parseInt(H.fontSize, 10) || 14,
        fontWeight: H.fontWeight || "400",
        textAlign: H.textAlign || "left",
        padding: parseInt(H.paddingTop, 10) || 0,
        opacity: Number(parseFloat(H.opacity || "1").toFixed(2)),
        boxShadow: H.boxShadow && H.boxShadow !== "none" ? H.boxShadow : "none",
        display: H.display || "block",
        flexDirection: H.flexDirection || "row",
        justifyContent: H.justifyContent || "flex-start",
        alignItems: H.alignItems || "stretch",
        gap: parseInt(H.gap || H.rowGap || "0", 10) || 0,
        animationPreset: dt || "none",
        animationDuration: Number.isFinite(It) && It >= 100 ? It : 400
      };
    }, co = (p) => {
      if (!p.head) return;
      let y = p.getElementById(gs);
      y || (y = p.createElement("style"), y.id = gs, y.textContent = Gp(), p.head.appendChild(y));
    }, fo = (p, y = q.value.animationDuration) => {
      const k = E.value, H = v.value?.contentDocument;
      if (!k || !H) return;
      if (re(), q.value.animationPreset = p, q.value.animationDuration = y, p === "none") {
        k.removeAttribute("data-lx-animation"), k.removeAttribute("data-lx-animation-duration"), k.style.removeProperty("animation"), Ce(() => h?.updateRect());
        return;
      }
      co(H);
      const dt = hs(p, y);
      k.setAttribute("data-lx-animation", p), k.setAttribute("data-lx-animation-duration", String(y)), k.style.setProperty("animation", "none", "important"), k.offsetWidth, k.style.setProperty("animation", dt, "important"), Ce(() => h?.updateRect());
    }, Au = () => {
      const p = E.value, y = v.value?.contentDocument;
      if (!p || !y || q.value.animationPreset === "none") return;
      co(y);
      const k = hs(
        q.value.animationPreset,
        q.value.animationDuration
      );
      p.style.setProperty("animation", "none", "important"), p.offsetWidth, p.style.setProperty("animation", k, "important");
    }, St = (p, y) => {
      if (!E.value) return;
      const k = E.value;
      re(), p === "borderRadius" ? (k.style.setProperty("border-radius", `${y}px`, "important"), q.value.borderRadius = Number(y)) : p === "fontSize" ? (k.style.setProperty("font-size", `${y}px`, "important"), k.querySelectorAll("h1,h2,h3,h4,h5,h6,p,span,a,button,label,li").forEach((H) => {
        H.style.setProperty("font-size", `${y}px`, "important");
      }), q.value.fontSize = Number(y)) : p === "fontWeight" ? (k.style.setProperty("font-weight", String(y), "important"), q.value.fontWeight = String(y)) : p === "textAlign" ? (k.style.setProperty("text-align", String(y), "important"), q.value.textAlign = String(y)) : p === "padding" ? (k.style.setProperty("padding", `${y}px`, "important"), q.value.padding = Number(y)) : p === "opacity" ? (k.style.setProperty("opacity", String(y), "important"), q.value.opacity = Number(y)) : p === "boxShadow" ? (k.style.setProperty("box-shadow", String(y), "important"), q.value.boxShadow = String(y)) : p === "backgroundColor" ? (k.style.setProperty("background-color", String(y), "important"), q.value.backgroundColor = String(y)) : p === "color" ? (k.style.setProperty("color", String(y), "important"), k.querySelectorAll("h1,h2,h3,h4,h5,h6,p,span,a,button,label,li").forEach((H) => {
        H.style.setProperty("color", String(y), "important");
      }), q.value.color = String(y)) : p === "display" ? (k.style.setProperty("display", String(y), "important"), q.value.display = String(y)) : p === "flexDirection" ? (k.style.setProperty("flex-direction", String(y), "important"), q.value.flexDirection = String(y)) : p === "justifyContent" ? (k.style.setProperty("justify-content", String(y), "important"), q.value.justifyContent = String(y)) : p === "alignItems" ? (k.style.setProperty("align-items", String(y), "important"), q.value.alignItems = String(y)) : p === "gap" && (k.style.setProperty("gap", `${y}px`, "important"), q.value.gap = Number(y)), Ce(() => {
        h?.updateRect();
      });
    }, _e = (p) => {
      const y = p.tagName?.toUpperCase();
      return ["HTML", "BODY", "HEAD", "STYLE", "SCRIPT", "TITLE", "META", "LINK"].includes(y) ? !0 : !!(p.hasAttribute("data-lx-hover-box") || p.closest(".moveable-control-box") || h?.isMoveableElement(p));
    }, vo = () => {
      if (x.value !== "design") return;
      const p = E.value;
      if (!p || _e(p)) return;
      re(), p.remove(), rr(ft("designPreview.deletedFeedback") || "已删除选中元素");
      const y = v.value?.contentDocument;
      y && Yr(y);
    }, po = () => {
      if (x.value !== "design") return;
      const p = E.value;
      if (!p || _e(p) || !p.parentElement) return;
      re();
      const y = p.cloneNode(!0);
      p.parentElement.insertBefore(y, p.nextSibling);
      const k = v.value?.contentDocument;
      k && Yr(k), ar(y), M.value = ft("designPreview.duplicatedFeedback") || "已复制选中组件";
    }, Ea = (p) => {
      if (!p || typeof p != "object") return !1;
      const y = p;
      return y.nodeType === 1 && typeof y.tagName == "string" && typeof y.style == "object";
    }, go = (p) => {
      if (x.value !== "design") return;
      const y = E.value;
      if (!y || _e(y) || !y.parentElement) return;
      const k = y.parentElement, H = p === "up" ? y.previousElementSibling : y.nextElementSibling;
      !H || Ea(H) && _e(H) || (re(), p === "up" ? k.insertBefore(y, H) : k.insertBefore(H, y), Ce(() => h?.updateRect()));
    }, _u = (p) => {
      const y = v.value?.contentDocument;
      if (!y?.body) return;
      x.value !== "design" && Wr("design"), re();
      const k = y.createElement("div");
      k.innerHTML = p.html.trim();
      const H = k.firstElementChild;
      if (!H) return;
      (E.value && !["IMG", "INPUT", "HR", "BR", "BUTTON"].includes(E.value.tagName) ? E.value : y.body).appendChild(H), j.value = !1, Yr(y), ar(H);
    }, Pa = (p) => {
      if (p.key === "Escape" && (j.value || ct.value)) {
        p.preventDefault(), pe();
        return;
      }
      if (T.value || C.value) return;
      const y = p.target;
      if (!(y && (y.tagName === "INPUT" || y.tagName === "TEXTAREA" || y.isContentEditable))) {
        if ((p.ctrlKey || p.metaKey) && p.key.toLowerCase() === "z") {
          p.preventDefault(), p.shiftKey ? Da() : lo();
          return;
        }
        if ((p.ctrlKey || p.metaKey) && p.key.toLowerCase() === "y") {
          p.preventDefault(), Da();
          return;
        }
        if ((p.ctrlKey || p.metaKey) && p.key.toLowerCase() === "d") {
          x.value === "design" && E.value && (p.preventDefault(), po());
          return;
        }
        if (x.value === "design" && E.value && (p.key === "Delete" || p.key === "Backspace")) {
          p.preventDefault(), vo();
          return;
        }
        !p.ctrlKey && !p.metaKey && !p.altKey && p.key.toLowerCase() === "c" && _.value && x.value === "design" && (p.preventDefault(), kt("comments"));
      }
    }, Ma = () => {
      g.value?.click();
    }, Yr = (p) => {
      !h || !p.body || (h.elementGuidelines = Array.from(p.body.querySelectorAll("*")).filter(
        (y) => !(Ea(y) && y.hasAttribute("data-lx-hover-box"))
      ));
    }, Bu = (p) => {
      if (m && p.body.contains(m))
        return m;
      const y = p.createElement("div");
      return y.setAttribute("data-lx-hover-box", "true"), y.style.position = "fixed", y.style.pointerEvents = "none", y.style.zIndex = "2147483640", y.style.border = "1.5px dashed #71717a", y.style.background = "rgba(24, 24, 27, 0.03)", y.style.borderRadius = "3px", y.style.display = "none", p.body.appendChild(y), m = y, y;
    }, nr = () => {
      m && (m.style.display = "none");
    }, zu = (p) => {
      p.body && (h && (h.destroy(), h = null), m = null, h = new Ip(p.body, {
        target: [],
        container: p.body,
        draggable: !0,
        resizable: !0,
        rotatable: !0,
        scalable: !1,
        warpable: !1,
        pinchable: !1,
        keepRatio: !1,
        origin: !0,
        edge: !0,
        throttleDrag: 0,
        throttleResize: 0,
        throttleRotate: 0,
        snappable: !0,
        snapThreshold: 5,
        isDisplaySnapDigit: !0,
        snapGap: !0,
        snapDirections: { top: !0, left: !0, bottom: !0, right: !0, center: !0, middle: !0 },
        elementSnapDirections: { top: !0, left: !0, bottom: !0, right: !0, center: !0, middle: !0 },
        snapContainer: p.body,
        elementGuidelines: Array.from(p.body.querySelectorAll("*"))
      }), h.on("dragStart", () => re()), h.on("resizeStart", () => re()), h.on("rotateStart", () => re()), h.on("drag", ({ target: y, transform: k }) => {
        y.style.transform = k, Xr(y);
      }), h.on("resize", ({ target: y, width: k, height: H, drag: dt }) => {
        y.style.width = `${k}px`, y.style.height = `${H}px`, y.style.transform = dt.transform, Xr(y);
      }), h.on("rotate", ({ target: y, transform: k }) => {
        y.style.transform = k, Xr(y);
      }), p.addEventListener("mousemove", (y) => {
        if (x.value !== "design" || T.value) {
          nr();
          return;
        }
        const k = y.target;
        if (!k || k === p.body || k === p.documentElement || k === E.value || _e(k)) {
          nr();
          return;
        }
        const H = k.getBoundingClientRect();
        if (H.width <= 0 || H.height <= 0) {
          nr();
          return;
        }
        const dt = Bu(p);
        dt.style.display = "block", dt.style.left = `${H.left}px`, dt.style.top = `${H.top}px`, dt.style.width = `${H.width}px`, dt.style.height = `${H.height}px`;
      }), p.addEventListener("mouseleave", nr), p.addEventListener("pointerdown", pe), p.addEventListener("click", (y) => {
        if (x.value !== "design" || T.value) return;
        const k = y.target;
        !k || k === p.body || k === p.documentElement || k.closest(".moveable-control-box") || h?.isMoveableElement(k) || (y.preventDefault(), y.stopPropagation(), nr(), ar(k));
      }, !0), p.addEventListener("dblclick", (y) => {
        if (x.value !== "design") return;
        const k = y.target;
        !k || k === p.body || k === p.documentElement || (y.preventDefault(), y.stopPropagation(), nr(), Lu(k));
      }, !0), p.addEventListener("keydown", Pa));
    }, Gu = (p) => {
      const y = [];
      let k = p, H = 0;
      for (; k && H < 16; ) {
        H += 1;
        const dt = k.tagName.toLowerCase();
        if (dt === "html" || (y.unshift(k), dt === "body")) break;
        k = k.parentElement;
      }
      b = y, R.value = Np(p);
    }, Nu = (p) => {
      const y = b[p];
      if (y) {
        if (y.tagName.toLowerCase() === "body") {
          rr();
          return;
        }
        ar(y);
      }
    }, ar = (p) => {
      h && (h.target = [p], h.updateRect(), Xr(p), Gu(p));
    }, Lu = (p) => {
      T.value = !0, re(), p.contentEditable = "true", p.focus();
      const y = v.value?.contentDocument, k = y?.defaultView || window, H = Fu(y || document, p), dt = k.getSelection();
      dt?.removeAllRanges(), H && dt?.addRange(H), h && (h.target = []);
      const It = () => {
        p.contentEditable = "false", T.value = !1, p.removeEventListener("blur", It), p.removeEventListener("keydown", Qt), h && (h.target = [p], h.updateRect(), Xr(p));
      }, Qt = (Gt) => {
        (Gt.key === "Escape" || Gt.key === "Enter" && !Gt.shiftKey && p.tagName !== "P") && (Gt.preventDefault(), p.blur());
      };
      p.addEventListener("blur", It), p.addEventListener("keydown", Qt);
    }, Fu = (p, y) => {
      try {
        const k = p.createRange();
        return k.selectNodeContents(y), k;
      } catch {
        return null;
      }
    }, Te = (p, y, k = !1) => {
      k ? re() : (et.value = [], J.value = [], Rt.unbind(), ge.clearVersions(), ge.recordVersion(p, "initial"), zt.clearComments(), Z.value = "none"), $.value = y, _.value = !0, C.value = !1, sd(p), E.value = null, S.value = !1, R.value = [], b = [], x.value = "design", M.value = ft("designPreview.modeDesignHint") || "点击组件可选中拖拽、调整尺寸、改样式与删除", Ce(() => {
        const H = v.value;
        if (!H) return;
        h && (h.target = []);
        const dt = H.contentDocument || H.contentWindow?.document;
        dt && (dt.open(), dt.write(p), dt.close(), setTimeout(() => {
          if (zu(dt), nt) {
            let It = null;
            try {
              It = dt.querySelector(nt);
            } catch {
              It = null;
            }
            nt = "", It && ar(It);
          }
        }, 150));
      });
    }, Hu = (p) => {
      Te(p.html, p.fileName);
    }, Vu = () => {
      const p = V.value.trim();
      if (!p) return;
      const y = /<html[\s>]/i.test(p) ? p : `<!DOCTYPE html><html lang="zh-CN"><head><meta charset="UTF-8"><style>body{font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;margin:0;padding:24px;}</style></head><body>${p}</body></html>`;
      Te(y, "pasted-prototype.html"), V.value = "", X.value = !1;
    }, Wu = (p) => {
      const y = p.target, k = y.files?.[0];
      if (!k) return;
      const H = new FileReader();
      H.onload = (dt) => {
        const It = String(dt.target?.result || "");
        Te(It, k.name);
      }, H.readAsText(k), y.value = "";
    }, Yu = (p) => {
      B.value = !1;
      const y = p.dataTransfer?.files?.[0];
      if (!y || !y.name.endsWith(".html") && !y.name.endsWith(".htm")) return;
      const k = new FileReader();
      k.onload = (H) => {
        const dt = String(H.target?.result || "");
        Te(dt, y.name);
      }, k.readAsText(y);
    }, Xu = () => {
      pe(), fe(), Rt.unbind(), ge.clearVersions(), zt.clearComments(), Z.value = "none", _.value = !1, C.value = !1, $.value = "", rr("未加载 HTML 文件"), et.value = [], J.value = [], x.value = "design", h && (h.destroy(), h = null), m = null;
      const p = v.value;
      if (p) {
        const y = p.contentDocument || p.contentWindow?.document;
        y && (y.open(), y.write("<html><body></body></html>"), y.close());
      }
    }, Xr = (p) => {
      if (!Ea(p)) {
        S.value = !1, E.value = null, R.value = [], b = [], x.value === "interactive" ? M.value = ft("designPreview.modeInteractiveHint") || "交互模式：支持正常点击、输入与网页原生交互" : M.value = _.value ? ft("designPreview.modeDesignHint") || "点击组件可选中拖拽、调整尺寸、改样式与删除" : "请先选择 HTML 文件";
        return;
      }
      S.value = !0, Ou(p);
      const y = Pr(p), k = p.getBoundingClientRect();
      M.value = `<${y}> · ${Math.round(k.width)} × ${Math.round(k.height)}`;
    }, ju = async () => {
      ct.value = !1;
      const p = C.value ? w.value : Ye();
      if (p)
        try {
          await navigator.clipboard.writeText(p), rt.value = !0, Zt(ft("designPreview.copiedHtml") || "已复制 HTML", "info", 2e3), setTimeout(() => {
            rt.value = !1;
          }, 1600);
        } catch {
          Zt("复制 HTML 失败，请检查剪贴板权限", "error", 3e3);
        }
    }, qu = () => {
      ct.value = !1;
      const p = C.value ? w.value : Ye();
      if (!p) return;
      const y = new Blob([p], { type: "text/html;charset=utf-8" }), k = URL.createObjectURL(y), H = document.createElement("a");
      H.href = k, H.download = $.value ? `modified-${$.value}` : "modified-page.html", H.click(), URL.revokeObjectURL(k);
    }, Uu = Ft(
      () => Mu.map((p) => ({
        value: p.id,
        label: ft(p.labelKey) || p.id
      }))
    ), Ku = [
      { value: 200, label: "0.2s" },
      { value: 400, label: "0.4s" },
      { value: 700, label: "0.7s" },
      { value: 1200, label: "1.2s" }
    ], Zu = Ft(() => E.value ? `<${Pr(E.value)}>` : $.value || "当前画布"), mr = async () => {
      const p = C.value ? w.value : Ye();
      if (!p) return null;
      try {
        const y = await Rt.save(p, $.value);
        return ge.recordVersion(p, "manual"), y;
      } catch (y) {
        const k = y instanceof Error ? y.message : "保存设计原型失败";
        return Zt(k, "error", 4500), null;
      }
    }, Ju = Ft(() => _.value ? C.value ? w.value : Ye() : ""), Ta = Ft(
      () => E.value ? Jr(E.value) : ""
    ), ho = Ft(
      () => E.value ? Pr(E.value) : ""
    ), Qu = (p) => {
      Te(p.html, $.value || "design-prototype.html", !0), ge.recordVersion(p.html, "restore"), Rt.markDirty();
    }, td = (p) => {
      const y = v.value?.contentDocument;
      if (!y) return;
      let k = null;
      try {
        k = y.querySelector(p);
      } catch {
        k = null;
      }
      if (!k) {
        Zt("原元素已变更，无法在当前画布定位", "info", 3e3);
        return;
      }
      x.value !== "design" && Wr("design"), k.scrollIntoView({ behavior: "smooth", block: "center" }), ar(k);
    }, ed = (p) => {
      const y = xt[p];
      !y || !y.isConnected || (x.value !== "design" && Wr("design"), y.scrollIntoView({ behavior: "smooth", block: "center" }), ar(y));
    }, rd = ({ index: p, direction: y }) => {
      const k = xt[p], H = k?.parentElement;
      if (!k || !H || _e(k)) return;
      const dt = Array.from(H.children).filter((Qt) => !_e(Qt)), It = dt.indexOf(k);
      if (!(It < 0)) {
        if (y === "up" && It > 0)
          re(), H.insertBefore(k, dt[It - 1]);
        else if (y === "down" && It < dt.length - 1) {
          re();
          const Qt = dt[It + 1].nextSibling;
          H.insertBefore(k, Qt);
        } else
          return;
        We(), Ce(() => h?.updateRect());
      }
    }, nd = (p) => {
      const y = xt[p];
      !y || _e(y) || (re(), y.style.display === "none" ? y.style.removeProperty("display") : y.style.setProperty("display", "none", "important"), We(), Ce(() => h?.updateRect()));
    }, ad = (p) => {
      const y = xt[p];
      !y || _e(y) || (re(), E.value === y && rr(), y.remove(), We());
    }, id = (p) => {
      E.value && zt.addComment(Ta.value, ho.value, p);
    }, ka = Ft(() => {
      const p = [];
      if (ut.value) {
        const y = qp(n());
        y && p.push(y);
      }
      return Tt.value.trim() && p.push(Tt.value.trim()), p.join(`

`);
    }), od = Ft(
      () => xs(Rt.boundPath.value || Tu($.value || "design-prototype.html"))
    ), sd = (p) => {
      const y = Xp(p);
      Mt.value = y;
      const k = {};
      for (const H of y) k[H.name] = H.value;
      Q.value = k;
    }, ld = (p, y) => {
      Q.value = { ...Q.value, [p]: y };
      const k = v.value?.contentDocument;
      k && (jp(k, Q.value), Rt.markDirty());
    }, ud = () => {
      Mn("请在 :root 中声明 --lx-tweak-primary、--lx-tweak-radius、--lx-tweak-spacing、--lx-tweak-font-size 等 CSS 变量并让页面核心样式消费它们，方便我在画布里实时调参");
    }, mo = async () => {
      ct.value = !1;
      const p = await mr();
      if (!p) return;
      const y = Up({
        fileName: $.value,
        filePath: p,
        variantPaths: xs(p),
        instruction: U.value.trim() || void 0,
        designTokens: ka.value || void 0
      });
      i("sendToChat", { prompt: y, autoSend: !0 }), Zt("已发送给 AI，处理完成后画布将自动刷新", "info", 2800), yt.value = !0;
    }, dd = async (p) => {
      yt.value = !1, Te(p.html, $.value || "design-prototype.html", !0), ge.recordVersion(p.html, "manual", `采用${p.label}`), await mr();
    }, yo = async (p) => {
      ct.value = !1;
      const y = await mr();
      if (!y) return;
      const k = Kp({
        fileName: $.value,
        filePath: y,
        framework: p
      });
      i("sendToChat", { prompt: k, autoSend: !0 }), Zt("已发送给 AI，处理完成后画布将自动刷新", "info", 2800);
    }, cd = () => {
      ct.value = !1, v.value?.contentWindow?.print();
    }, fd = async () => {
      ct.value = !1;
      const p = v.value, y = p?.contentDocument, k = C.value ? w.value : Ye();
      if (!p || !y || !k) return;
      const H = Math.max(390, Math.round(p.clientWidth || 1200)), dt = Math.max(480, Math.round(y.documentElement.scrollHeight || p.clientHeight || 800)), It = new XMLSerializer().serializeToString(y.documentElement), Qt = `<svg xmlns="http://www.w3.org/2000/svg" width="${H}" height="${dt}"><foreignObject width="100%" height="100%">${It}</foreignObject></svg>`, Gt = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(Qt)}`;
      try {
        const xe = new Image();
        await new Promise((qr, $a) => {
          xe.onload = () => qr(), xe.onerror = () => $a(new Error("PNG 渲染失败")), xe.src = Gt;
        });
        const Be = document.createElement("canvas");
        Be.width = H * 2, Be.height = dt * 2;
        const ke = Be.getContext("2d");
        if (!ke) throw new Error("画布上下文不可用");
        ke.scale(2, 2), ke.fillStyle = "#ffffff", ke.fillRect(0, 0, H, dt), ke.drawImage(xe, 0, 0, H, dt);
        const Tn = Be.toDataURL("image/png"), jr = document.createElement("a");
        jr.href = Tn, jr.download = ($.value ? $.value.replace(/\.html?$/i, "") : "design-prototype") + ".png", jr.click();
      } catch {
        Zt("当前页面含外部受限资源，请使用「打印 / 导出 PDF」", "error", 4e3);
      }
    }, bo = async () => {
      const p = v.value, y = p?.contentDocument;
      if (!p || !y?.documentElement || C.value) return null;
      const k = Math.max(390, Math.min(1440, Math.round(p.clientWidth || 1200))), H = Math.max(480, Math.min(2e3, Math.round(y.documentElement.scrollHeight || p.clientHeight || 800))), dt = y.documentElement.cloneNode(!0);
      dt.querySelectorAll(".moveable-control-box, [data-lx-hover-box]").forEach((xe) => xe.remove());
      const It = new XMLSerializer().serializeToString(dt), Qt = `<svg xmlns="http://www.w3.org/2000/svg" width="${k}" height="${H}"><foreignObject width="100%" height="100%">${It}</foreignObject></svg>`, Gt = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(Qt)}`;
      try {
        const xe = new Image();
        await new Promise((qr, $a) => {
          xe.onload = () => qr(), xe.onerror = () => $a(new Error("画布截图渲染失败")), xe.src = Gt;
        });
        const Be = document.createElement("canvas");
        Be.width = k, Be.height = H;
        const ke = Be.getContext("2d");
        if (!ke) return null;
        ke.fillStyle = "#ffffff", ke.fillRect(0, 0, k, H), ke.drawImage(xe, 0, 0, k, H);
        const Tn = await new Promise((qr) => Be.toBlob(qr, "image/png"));
        if (!Tn) return null;
        const jr = $.value ? $.value.replace(/\.html?$/i, "") : "design-prototype";
        return new File([Tn], `${jr}-snapshot.png`, { type: "image/png" });
      } catch {
        return null;
      }
    }, vd = async () => {
      const p = zt.unresolvedComments.value;
      if (p.length === 0) return;
      const y = await mr();
      if (!y) return;
      const k = Yp({
        fileName: $.value,
        filePath: y,
        comments: p.map((dt) => ({
          selector: dt.selector,
          elementLabel: dt.elementLabel,
          text: dt.text
        })),
        designTokens: ka.value || void 0
      }), H = F.value ? await bo() : null;
      i("sendToChat", { prompt: k, files: H ? [H] : void 0, autoSend: !0 }), Zt("已发送给 AI，处理完成后画布将自动刷新", "info", 2800);
    }, Mn = async (p) => {
      const y = (p ?? U.value).trim();
      if (!y) return;
      const k = await mr();
      if (!k) return;
      const H = E.value, dt = v.value?.contentDocument?.defaultView || window, It = H ? ys(H.getBoundingClientRect(), dt.getComputedStyle(H)) : void 0, Qt = Wp({
        instruction: y,
        fileName: $.value,
        filePath: k,
        selector: H ? Jr(H) : void 0,
        elementHtml: H ? H.outerHTML : void 0,
        styleSummary: It,
        designTokens: ka.value || void 0
      }), Gt = F.value ? await bo() : null;
      i("sendToChat", { prompt: Qt, files: Gt ? [Gt] : void 0, autoSend: !0 }), Zt("已发送给 AI，处理完成后画布将自动刷新", "info", 2800), p || (U.value = "");
    };
    let Ra;
    const pd = (p) => {
      if (!a.active) return;
      const y = Tr().designCanvas;
      if (!y) return;
      const k = y.respond;
      try {
        if (p.action === "get_state") {
          const H = E.value, dt = v.value?.contentDocument?.defaultView || window, It = H ? {
            selector: Jr(H),
            label: Pr(H),
            styleSummary: ys(H.getBoundingClientRect(), dt.getComputedStyle(H))
          } : null, Qt = !!p.payload?.includeHtml;
          k({
            requestId: p.requestId,
            ok: !0,
            data: {
              active: _.value,
              fileName: $.value,
              boundPath: Rt.boundPath.value,
              viewportWidth: A.value,
              selected: It,
              tweakVars: Mt.value.map((Gt) => ({ name: Gt.name, value: Q.value[Gt.name] ?? Gt.value })),
              comments: zt.comments.value.map((Gt) => ({
                id: Gt.id,
                selector: Gt.selector,
                elementLabel: Gt.elementLabel,
                text: Gt.text,
                resolved: Gt.resolved
              })),
              html: Qt ? C.value ? w.value : Ye() : void 0
            }
          });
          return;
        }
        if (p.action === "resolve_comment") {
          const H = !!p.payload?.all, dt = typeof p.payload?.commentId == "string" ? p.payload.commentId : "";
          let It = 0;
          if (H)
            It = zt.unresolvedComments.value.length, zt.resolveAll();
          else if (dt) {
            const Qt = zt.comments.value.find((Gt) => Gt.id === dt);
            if (!Qt) {
              k({ requestId: p.requestId, ok: !1, code: "TARGET_NOT_FOUND", error: `未找到批注: ${dt}` });
              return;
            }
            Qt.resolved || (zt.toggleResolve(dt), It = 1);
          }
          k({
            requestId: p.requestId,
            ok: !0,
            data: {
              resolvedCount: It,
              remainingCount: zt.unresolvedComments.value.length
            }
          });
          return;
        }
        k({ requestId: p.requestId, ok: !1, error: `不支持的 Design MCP 动作: ${p.action}` });
      } catch (H) {
        k({
          requestId: p.requestId,
          ok: !1,
          error: H instanceof Error ? H.message : "Design 画布处理 MCP 请求失败"
        });
      }
    };
    return Ps(async () => {
      window.addEventListener("keydown", Pa), window.addEventListener("pointerdown", Sn), window.addEventListener("resize", pe), Ra = Tr().designCanvas?.onRequest(pd), await Ce(), a.initialContent && Te(a.initialContent, a.initialFileName || "preview.html");
    }), qn(() => [a.initialContent, a.initialFileName], ([p, y]) => {
      p && (!_.value || y !== $.value) && Te(p, y || "preview.html");
    }), Es(() => {
      window.removeEventListener("keydown", Pa), window.removeEventListener("pointerdown", Sn), window.removeEventListener("resize", pe), fe(), Ra?.(), Ra = void 0, h?.destroy(), h = null, m = null;
    }), (p, y) => (at(), lt(
      "div",
      {
        ref_key: "containerRef",
        ref: o,
        class: D([p.$style.designCanvasContainer])
      },
      [
        P(
          "p",
          am,
          st(Vr.value),
          1
          /* TEXT */
        ),
        P(
          "input",
          {
            ref_key: "fileInputRef",
            ref: g,
            type: "file",
            accept: ".html,.htm",
            class: "hidden",
            style: { display: "none" },
            onChange: Wu
          },
          null,
          544
          /* NEED_HYDRATION, NEED_PATCH */
        ),
        bt(" 顶部主控制栏（固定单行结构 + 定宽槽位，不随模式/状态变化重排） "),
        P(
          "div",
          {
            class: D([p.$style.designTopBar]),
            role: "toolbar",
            "aria-label": "设计画布工具栏"
          },
          [
            P(
              "div",
              {
                class: D([p.$style.selectionStatus, { [p.$style.isActive]: S.value }])
              },
              [
                P(
                  "span",
                  {
                    class: D([p.$style.statusDot])
                  },
                  null,
                  2
                  /* CLASS */
                ),
                P("span", {
                  class: D([p.$style.statusText]),
                  title: M.value
                }, st(M.value), 11, im)
              ],
              2
              /* CLASS */
            ),
            P(
              "div",
              {
                class: D([p.$style.designActions, { [p.$style.isEmptyActions]: !_.value }]),
                onScroll: pe
              },
              [
                _.value ? (at(), lt(
                  le,
                  { key: 0 },
                  [
                    bt(" 模式切换：设计模式 vs 交互模式 vs 源码 "),
                    P(
                      "div",
                      {
                        class: D([p.$style.modeSwitch]),
                        role: "group",
                        "aria-label": "画布模式"
                      },
                      [
                        P("button", {
                          type: "button",
                          class: D({ [p.$style.isSelected]: !C.value && x.value === "design" }),
                          "aria-pressed": !C.value && x.value === "design",
                          onClick: y[0] || (y[0] = (k) => Wr("design")),
                          title: ot(ft)("designPreview.modeDesignHint") || "设计模式：可点击选中组件、调整尺寸样式与删除"
                        }, st(ot(ft)("designPreview.modeDesign") || "设计模式"), 11, om),
                        P("button", {
                          type: "button",
                          class: D({ [p.$style.isSelected]: !C.value && x.value === "interactive" }),
                          "aria-pressed": !C.value && x.value === "interactive",
                          onClick: y[1] || (y[1] = (k) => Wr("interactive")),
                          title: ot(ft)("designPreview.modeInteractiveHint") || "交互模式：支持正常点击、输入与网页原生交互"
                        }, st(ot(ft)("designPreview.modeInteractive") || "交互模式"), 11, sm),
                        P("button", {
                          type: "button",
                          class: D({ [p.$style.isSelected]: C.value }),
                          "aria-pressed": C.value,
                          onClick: $u,
                          title: ot(ft)("designPreview.modeCodeHint") || "查看并编辑当前画布 HTML 源码"
                        }, st(ot(ft)("designPreview.modeCode") || "源码"), 11, lm)
                      ],
                      2
                      /* CLASS */
                    ),
                    bt(" 撤销 / 重做操作（常驻占位，非设计模式时置灰） "),
                    P(
                      "div",
                      {
                        class: D([p.$style.undoRedoGroup]),
                        role: "group",
                        "aria-label": "历史操作"
                      },
                      [
                        P("button", {
                          type: "button",
                          class: D([p.$style.undoRedoBtn]),
                          disabled: !wt.value || et.value.length === 0,
                          onClick: lo,
                          title: `${ot(ft)("designPreview.undo") || "撤销"} (Ctrl+Z)`,
                          "aria-label": ot(ft)("designPreview.undo") || "撤销"
                        }, [...y[83] || (y[83] = [
                          P(
                            "svg",
                            {
                              class: "w-3.5 h-3.5",
                              fill: "none",
                              viewBox: "0 0 24 24",
                              stroke: "currentColor",
                              "aria-hidden": "true"
                            },
                            [
                              P("path", {
                                "stroke-linecap": "round",
                                "stroke-linejoin": "round",
                                "stroke-width": "2",
                                d: "M3 10h10a5 5 0 015 5v2m0 0l-4-4m4 4l4-4M3 10l4-4m-4 4l4 4"
                              })
                            ],
                            -1
                            /* CACHED */
                          )
                        ])], 10, um),
                        P("button", {
                          type: "button",
                          class: D([p.$style.undoRedoBtn]),
                          disabled: !wt.value || J.value.length === 0,
                          onClick: Da,
                          title: `${ot(ft)("designPreview.redo") || "重做"} (Ctrl+Shift+Z / Ctrl+Y)`,
                          "aria-label": ot(ft)("designPreview.redo") || "重做"
                        }, [...y[84] || (y[84] = [
                          P(
                            "svg",
                            {
                              class: "w-3.5 h-3.5",
                              fill: "none",
                              viewBox: "0 0 24 24",
                              stroke: "currentColor",
                              "aria-hidden": "true"
                            },
                            [
                              P("path", {
                                "stroke-linecap": "round",
                                "stroke-linejoin": "round",
                                "stroke-width": "2",
                                d: "M21 10H11a5 5 0 00-5 5v2m0 0l4-4m-4 4l-4-4m14-6l-4-4m4 4l-4 4"
                              })
                            ],
                            -1
                            /* CACHED */
                          )
                        ])], 10, dm)
                      ],
                      2
                      /* CLASS */
                    ),
                    bt(" 快速插入组件（常驻占位） "),
                    P("button", {
                      ref_key: "insertTriggerRef",
                      ref: s,
                      type: "button",
                      class: D([p.$style.btnSecondaryAction]),
                      "aria-haspopup": "menu",
                      "aria-expanded": j.value,
                      disabled: !wt.value,
                      onClick: hr
                    }, " + " + st(ot(ft)("designPreview.insertBlock") || "插入组件"), 11, cm),
                    P(
                      "span",
                      {
                        class: D([p.$style.toolbarDivider]),
                        role: "separator",
                        "aria-orientation": "vertical"
                      },
                      null,
                      2
                      /* CLASS */
                    ),
                    bt(" 视口尺寸切换器（常驻占位） "),
                    P(
                      "div",
                      {
                        class: D([p.$style.deviceSwitch]),
                        role: "group",
                        "aria-label": "视口尺寸"
                      },
                      [
                        P("button", {
                          type: "button",
                          disabled: C.value,
                          class: D({ [p.$style.isSelected]: !G.value && A.value === "100%" }),
                          "aria-pressed": !G.value && A.value === "100%",
                          onClick: y[2] || (y[2] = (k) => er("100%")),
                          title: "桌面自适应"
                        }, "桌面", 10, fm),
                        P("button", {
                          type: "button",
                          disabled: C.value,
                          class: D({ [p.$style.isSelected]: !G.value && A.value === "768px" }),
                          "aria-pressed": !G.value && A.value === "768px",
                          onClick: y[3] || (y[3] = (k) => er("768px")),
                          title: "平板 768px"
                        }, "平板", 10, vm),
                        P("button", {
                          type: "button",
                          disabled: C.value,
                          class: D({ [p.$style.isSelected]: !G.value && A.value === "390px" }),
                          "aria-pressed": !G.value && A.value === "390px",
                          onClick: y[4] || (y[4] = (k) => er("390px")),
                          title: "手机 390px"
                        }, "手机", 10, pm),
                        P("button", {
                          type: "button",
                          disabled: C.value,
                          class: D({ [p.$style.isSelected]: G.value }),
                          "aria-pressed": G.value,
                          onClick: Ca,
                          title: "并排对比桌面与手机视口"
                        }, "双端对比", 10, gm)
                      ],
                      2
                      /* CLASS */
                    ),
                    bt(" 缩放倍率（常驻占位） "),
                    P("div", {
                      class: D([p.$style.deviceSwitch, p.$style.zoomSwitch]),
                      role: "group",
                      "aria-label": "缩放倍率",
                      title: ot(ft)("designPreview.zoomLabel") || "缩放"
                    }, [
                      P("button", {
                        type: "button",
                        disabled: C.value,
                        class: D({ [p.$style.isSelected]: W.value === 0.75 }),
                        "aria-pressed": W.value === 0.75,
                        onClick: y[5] || (y[5] = (k) => W.value = 0.75)
                      }, "75%", 10, mm),
                      P("button", {
                        type: "button",
                        disabled: C.value,
                        class: D({ [p.$style.isSelected]: W.value === 1 }),
                        "aria-pressed": W.value === 1,
                        onClick: y[6] || (y[6] = (k) => W.value = 1)
                      }, "100%", 10, ym),
                      P("button", {
                        type: "button",
                        disabled: C.value,
                        class: D({ [p.$style.isSelected]: W.value === 1.25 }),
                        "aria-pressed": W.value === 1.25,
                        onClick: y[7] || (y[7] = (k) => W.value = 1.25)
                      }, "125%", 10, bm)
                    ], 10, hm),
                    P(
                      "span",
                      {
                        class: D([p.$style.toolbarDivider]),
                        role: "separator",
                        "aria-orientation": "vertical"
                      },
                      null,
                      2
                      /* CLASS */
                    ),
                    bt(" 文件与保存（定宽状态胶囊，不挤压按钮） "),
                    P(
                      "div",
                      {
                        class: D([p.$style.toolbarInlineGroup]),
                        role: "group",
                        "aria-label": "文件与保存"
                      },
                      [
                        P(
                          "button",
                          {
                            type: "button",
                            class: D([p.$style.btnPrimaryAction]),
                            onClick: Ma,
                            title: "选择本地 HTML 文件并渲染到画布"
                          },
                          st(ot(ft)("designPreview.replaceFile") || "更换文件"),
                          3
                          /* TEXT, CLASS */
                        ),
                        P("button", {
                          type: "button",
                          class: D([p.$style.btnSecondaryAction]),
                          disabled: ot(Rt).status.value === "saving",
                          title: "保存到工作区 .lingxi/design/，Agent 改写该文件后画布自动刷新",
                          onClick: mr
                        }, " 保存 ", 10, xm),
                        P("span", {
                          class: D([p.$style.designDocStatus, Lt.value]),
                          title: wa.value
                        }, st(Pn.value), 11, Cm)
                      ],
                      2
                      /* CLASS */
                    ),
                    P(
                      "span",
                      {
                        class: D([p.$style.toolbarDivider]),
                        role: "separator",
                        "aria-orientation": "vertical"
                      },
                      null,
                      2
                      /* CLASS */
                    ),
                    bt(" 辅助抽屉（计数按钮定宽） "),
                    P(
                      "div",
                      {
                        class: D([p.$style.toolbarInlineGroup]),
                        role: "group",
                        "aria-label": "辅助面板"
                      },
                      [
                        P("button", {
                          type: "button",
                          class: D([p.$style.btnSecondaryAction, { [p.$style.isDrawerActive]: Z.value === "outline" }]),
                          "aria-pressed": Z.value === "outline",
                          title: "DOM 层级树：查看结构、调序与显隐",
                          onClick: y[8] || (y[8] = (k) => kt("outline"))
                        }, " 层级 ", 10, wm),
                        P("button", {
                          type: "button",
                          class: D([p.$style.btnSecondaryAction, p.$style.btnCounterAction, { [p.$style.isDrawerActive]: Z.value === "comments" }]),
                          "aria-pressed": Z.value === "comments",
                          title: "元素评论与批量批注 (快捷键 C)",
                          onClick: y[9] || (y[9] = (k) => kt("comments"))
                        }, [
                          y[85] || (y[85] = P(
                            "span",
                            null,
                            "评论",
                            -1
                            /* CACHED */
                          )),
                          P(
                            "span",
                            {
                              class: D([p.$style.actionCountBadge])
                            },
                            st(ot(zt).unresolvedComments.value.length),
                            3
                            /* TEXT, CLASS */
                          )
                        ], 10, Sm),
                        P("button", {
                          type: "button",
                          class: D([p.$style.btnSecondaryAction, p.$style.btnCounterAction, { [p.$style.isDrawerActive]: Z.value === "versions" }]),
                          "aria-pressed": Z.value === "versions",
                          title: "查看版本历史、对比差异与回退",
                          onClick: y[10] || (y[10] = (k) => kt("versions"))
                        }, [
                          y[86] || (y[86] = P(
                            "span",
                            null,
                            "版本",
                            -1
                            /* CACHED */
                          )),
                          P(
                            "span",
                            {
                              class: D([p.$style.actionCountBadge])
                            },
                            st(ot(ge).versions.value.length),
                            3
                            /* TEXT, CLASS */
                          )
                        ], 10, Dm),
                        P("button", {
                          type: "button",
                          class: D([p.$style.btnSecondaryAction, { [p.$style.isDrawerActive]: Z.value === "tweaks" }]),
                          "aria-pressed": Z.value === "tweaks",
                          title: "实时调参 (--lx-tweak-*) 与设计系统注入",
                          onClick: y[11] || (y[11] = (k) => kt("tweaks"))
                        }, " 调参 ", 10, Em)
                      ],
                      2
                      /* CLASS */
                    ),
                    bt(" 方案、导出与清空菜单（合并低频操作，固定靠右） "),
                    P(
                      "div",
                      {
                        class: D([p.$style.exportMenuGroup]),
                        role: "group",
                        "aria-label": "方案与导出"
                      },
                      [
                        P("button", {
                          ref_key: "exportTriggerRef",
                          ref: l,
                          type: "button",
                          class: D([p.$style.btnSecondaryAction]),
                          "aria-haspopup": "menu",
                          "aria-expanded": ct.value,
                          onClick: Hr
                        }, " 方案与导出 ▾ ", 10, Pm)
                      ],
                      2
                      /* CLASS */
                    )
                  ],
                  64
                  /* STABLE_FRAGMENT */
                )) : (at(), lt(
                  "button",
                  {
                    key: 1,
                    type: "button",
                    class: D([p.$style.btnPrimaryAction]),
                    onClick: Ma,
                    title: "选择本地 HTML 文件并渲染到画布"
                  },
                  st(ot(ft)("designPreview.openFile") || "选择 HTML 文件"),
                  3
                  /* TEXT, CLASS */
                ))
              ],
              34
              /* CLASS, NEED_HYDRATION */
            )
          ],
          2
          /* CLASS */
        ),
        bt(" 样式属性栏（固定两行高度：未选中或交互模式置灰占位，彻底消除画布跳动） "),
        _.value && !C.value ? (at(), lt(
          "div",
          {
            key: 0,
            class: D([p.$style.designInspectorBar, { [p.$style.isInspectorDisabled]: !L.value }]),
            role: "toolbar",
            "aria-label": "元素样式属性栏"
          },
          [
            bt(" 第 1 行：视觉样式与文字排版 "),
            P(
              "div",
              {
                class: D([p.$style.inspectorRow])
              },
              [
                bt(" 背景色调节 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "背景色"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "背景",
                      2
                      /* CLASS */
                    ),
                    P("div", Mm, [
                      P("input", {
                        type: "color",
                        class: D([p.$style.colorPicker]),
                        disabled: !L.value,
                        value: q.value.backgroundColor,
                        onInput: y[12] || (y[12] = (k) => St("backgroundColor", k.target.value)),
                        title: "选择自定义背景色",
                        "aria-label": "自定义背景色"
                      }, null, 42, Tm),
                      P(
                        "div",
                        {
                          class: D([p.$style.colorPresets])
                        },
                        [
                          P("button", {
                            type: "button",
                            class: D([p.$style.optionPill]),
                            disabled: !L.value,
                            onClick: y[13] || (y[13] = (k) => St("backgroundColor", "transparent")),
                            title: ot(ft)("designPreview.transparentBg") || "透明"
                          }, st(ot(ft)("designPreview.transparentBg") || "透明"), 11, km),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-surface"]),
                            disabled: !L.value,
                            onClick: y[14] || (y[14] = (k) => St("backgroundColor", "#ffffff")),
                            title: "纯白",
                            "aria-label": "纯白背景"
                          }, null, 10, Rm),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-surface"]),
                            disabled: !L.value,
                            onClick: y[15] || (y[15] = (k) => St("backgroundColor", "#0f172a")),
                            title: "暗黑",
                            "aria-label": "暗黑背景"
                          }, null, 10, $m),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-accent"]),
                            disabled: !L.value,
                            onClick: y[16] || (y[16] = (k) => St("backgroundColor", "#2563eb")),
                            title: "蓝色",
                            "aria-label": "蓝色背景"
                          }, null, 10, Im),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-success"]),
                            disabled: !L.value,
                            onClick: y[17] || (y[17] = (k) => St("backgroundColor", "#059669")),
                            title: "翠绿",
                            "aria-label": "翠绿背景"
                          }, null, 10, Om),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-danger"]),
                            disabled: !L.value,
                            onClick: y[18] || (y[18] = (k) => St("backgroundColor", "#f43f5e")),
                            title: "粉红",
                            "aria-label": "粉红背景"
                          }, null, 10, Am),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-warning"]),
                            disabled: !L.value,
                            onClick: y[19] || (y[19] = (k) => St("backgroundColor", "#f59e0b")),
                            title: "琥珀",
                            "aria-label": "琥珀背景"
                          }, null, 10, _m)
                        ],
                        2
                        /* CLASS */
                      )
                    ])
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "span",
                  {
                    class: D([p.$style.inspectorDivider]),
                    role: "separator",
                    "aria-orientation": "vertical"
                  },
                  null,
                  2
                  /* CLASS */
                ),
                bt(" 文字色调节 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "文字颜色"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "文字",
                      2
                      /* CLASS */
                    ),
                    P("div", Bm, [
                      P("input", {
                        type: "color",
                        class: D([p.$style.colorPicker]),
                        disabled: !L.value,
                        value: q.value.color,
                        onInput: y[20] || (y[20] = (k) => St("color", k.target.value)),
                        title: "选择自定义文字色",
                        "aria-label": "自定义文字色"
                      }, null, 42, zm),
                      P(
                        "div",
                        {
                          class: D([p.$style.colorPresets])
                        },
                        [
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-surface", "border", "border-lx-border-strong"]),
                            disabled: !L.value,
                            onClick: y[21] || (y[21] = (k) => St("color", "#0f172a")),
                            title: "深色字",
                            "aria-label": "深色文字"
                          }, null, 10, Gm),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-surface", "border", "border-lx-border-strong"]),
                            disabled: !L.value,
                            onClick: y[22] || (y[22] = (k) => St("color", "#ffffff")),
                            title: "白色字",
                            "aria-label": "白色文字"
                          }, null, 10, Nm),
                          P("button", {
                            type: "button",
                            class: D([p.$style.presetBtn, "bg-lx-accent"]),
                            disabled: !L.value,
                            onClick: y[23] || (y[23] = (k) => St("color", "#2563eb")),
                            title: "蓝色字",
                            "aria-label": "蓝色文字"
                          }, null, 10, Lm)
                        ],
                        2
                        /* CLASS */
                      )
                    ])
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "span",
                  {
                    class: D([p.$style.inspectorDivider]),
                    role: "separator",
                    "aria-orientation": "vertical"
                  },
                  null,
                  2
                  /* CLASS */
                ),
                bt(" 圆角调节 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "圆角"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "圆角",
                      2
                      /* CLASS */
                    ),
                    P("div", Fm, [
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.borderRadius === 0 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.borderRadius === 0,
                        onClick: y[24] || (y[24] = (k) => St("borderRadius", 0))
                      }, "0", 10, Hm),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.borderRadius === 8 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.borderRadius === 8,
                        onClick: y[25] || (y[25] = (k) => St("borderRadius", 8))
                      }, "8", 10, Vm),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.borderRadius === 16 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.borderRadius === 16,
                        onClick: y[26] || (y[26] = (k) => St("borderRadius", 16))
                      }, "16", 10, Wm),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.borderRadius >= 999 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.borderRadius >= 999,
                        onClick: y[27] || (y[27] = (k) => St("borderRadius", 9999))
                      }, "全圆", 10, Ym)
                    ])
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "span",
                  {
                    class: D([p.$style.inspectorDivider]),
                    role: "separator",
                    "aria-orientation": "vertical"
                  },
                  null,
                  2
                  /* CLASS */
                ),
                bt(" 内边距调节 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "边距"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "边距",
                      2
                      /* CLASS */
                    ),
                    P("div", Xm, [
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.padding === 0 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.padding === 0,
                        onClick: y[28] || (y[28] = (k) => St("padding", 0))
                      }, "0", 10, jm),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.padding === 8 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.padding === 8,
                        onClick: y[29] || (y[29] = (k) => St("padding", 8))
                      }, "8", 10, qm),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.padding === 16 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.padding === 16,
                        onClick: y[30] || (y[30] = (k) => St("padding", 16))
                      }, "16", 10, Um),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.padding === 24 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.padding === 24,
                        onClick: y[31] || (y[31] = (k) => St("padding", 24))
                      }, "24", 10, Km)
                    ])
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "span",
                  {
                    class: D([p.$style.inspectorDivider]),
                    role: "separator",
                    "aria-orientation": "vertical"
                  },
                  null,
                  2
                  /* CLASS */
                ),
                bt(" 字号与对齐 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "字号与对齐"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "字号",
                      2
                      /* CLASS */
                    ),
                    P("div", Zm, [
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill]),
                        disabled: !L.value,
                        title: "减小字号 2px",
                        onClick: y[32] || (y[32] = (k) => St("fontSize", Math.max(8, q.value.fontSize - 2)))
                      }, "A-", 10, Jm),
                      P("input", {
                        type: "number",
                        min: "8",
                        max: "144",
                        class: D([p.$style.fontSizeInput]),
                        disabled: !L.value,
                        value: q.value.fontSize,
                        title: ot(ft)("designPreview.fontSizeInput") || "自定义字号 (px)",
                        "aria-label": "自定义字号",
                        onChange: y[33] || (y[33] = (k) => St("fontSize", Math.max(8, Math.min(144, Number(k.target.value) || 14))))
                      }, null, 42, Qm),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.fontSize === 14 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.fontSize === 14,
                        onClick: y[34] || (y[34] = (k) => St("fontSize", 14))
                      }, "14", 10, ty),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.fontSize === 18 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.fontSize === 18,
                        onClick: y[35] || (y[35] = (k) => St("fontSize", 18))
                      }, "18", 10, ey),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.fontSize === 24 }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.fontSize === 24,
                        onClick: y[36] || (y[36] = (k) => St("fontSize", 24))
                      }, "24", 10, ry),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill]),
                        disabled: !L.value,
                        title: "增大字号 2px",
                        onClick: y[37] || (y[37] = (k) => St("fontSize", Math.min(144, q.value.fontSize + 2)))
                      }, "A+", 10, ny)
                    ]),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill, "font-bold", "ml-1", { [p.$style.isSelected]: L.value && (Number(q.value.fontWeight) >= 600 || q.value.fontWeight === "bold") }]),
                      disabled: !L.value,
                      "aria-pressed": L.value && (Number(q.value.fontWeight) >= 600 || q.value.fontWeight === "bold"),
                      onClick: y[38] || (y[38] = (k) => St("fontWeight", Number(q.value.fontWeight) >= 600 || q.value.fontWeight === "bold" ? "400" : "700")),
                      title: "切换粗体"
                    }, " B ", 10, ay),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.textAlign === "left" }]),
                      disabled: !L.value,
                      "aria-pressed": L.value && q.value.textAlign === "left",
                      onClick: y[39] || (y[39] = (k) => St("textAlign", "left")),
                      title: ot(ft)("designPreview.alignLeft") || "左对齐"
                    }, "左", 10, iy),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.textAlign === "center" }]),
                      disabled: !L.value,
                      "aria-pressed": L.value && q.value.textAlign === "center",
                      onClick: y[40] || (y[40] = (k) => St("textAlign", "center")),
                      title: ot(ft)("designPreview.alignCenter") || "居中对齐"
                    }, "中", 10, oy),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.textAlign === "right" }]),
                      disabled: !L.value,
                      "aria-pressed": L.value && q.value.textAlign === "right",
                      onClick: y[41] || (y[41] = (k) => St("textAlign", "right")),
                      title: ot(ft)("designPreview.alignRight") || "右对齐"
                    }, "右", 10, sy)
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "span",
                  {
                    class: D([p.$style.inspectorDivider]),
                    role: "separator",
                    "aria-orientation": "vertical"
                  },
                  null,
                  2
                  /* CLASS */
                ),
                bt(" 阴影调节 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "阴影"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "阴影",
                      2
                      /* CLASS */
                    ),
                    P("div", ly, [
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.boxShadow === "none" }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.boxShadow === "none",
                        onClick: y[42] || (y[42] = (k) => St("boxShadow", "none"))
                      }, "无", 10, uy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.boxShadow.includes("0.08") }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.boxShadow.includes("0.08"),
                        onClick: y[43] || (y[43] = (k) => St("boxShadow", "0 4px 12px rgba(0, 0, 0, 0.08)"))
                      }, "轻", 10, dy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.boxShadow.includes("0.14") }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.boxShadow.includes("0.14"),
                        onClick: y[44] || (y[44] = (k) => St("boxShadow", "0 14px 32px rgba(0, 0, 0, 0.14)"))
                      }, "强", 10, cy)
                    ])
                  ],
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            ),
            bt(" 第 2 行：布局（常驻占位） + 过渡动画（定宽常驻占位） + 右侧固定图层元素操作 "),
            P(
              "div",
              {
                class: D([p.$style.inspectorRow])
              },
              [
                bt(" 流式布局调节（Flex / Grid），子按钮常驻避免展开挤走后方控件 "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup]),
                    role: "group",
                    "aria-label": "布局"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      "布局",
                      2
                      /* CLASS */
                    ),
                    P("div", fy, [
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.display === "block" }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.display === "block",
                        onClick: y[45] || (y[45] = (k) => St("display", "block"))
                      }, "块", 10, vy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && Dt.value }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && Dt.value,
                        onClick: y[46] || (y[46] = (k) => St("display", "flex"))
                      }, "Flex", 10, py),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && q.value.display.includes("grid") }]),
                        disabled: !L.value,
                        "aria-pressed": L.value && q.value.display.includes("grid"),
                        onClick: y[47] || (y[47] = (k) => St("display", "grid"))
                      }, "Grid", 10, gy)
                    ]),
                    P("div", hy, [
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && Dt.value && q.value.flexDirection === "row" }]),
                        disabled: !L.value || !Dt.value,
                        "aria-pressed": L.value && Dt.value && q.value.flexDirection === "row",
                        onClick: y[48] || (y[48] = (k) => St("flexDirection", "row")),
                        title: "横向排列"
                      }, "横", 10, my),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && Dt.value && q.value.flexDirection === "column" }]),
                        disabled: !L.value || !Dt.value,
                        "aria-pressed": L.value && Dt.value && q.value.flexDirection === "column",
                        onClick: y[49] || (y[49] = (k) => St("flexDirection", "column")),
                        title: "纵向排列"
                      }, "纵", 10, yy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && Dt.value && q.value.justifyContent === "center" }]),
                        disabled: !L.value || !Dt.value,
                        "aria-pressed": L.value && Dt.value && q.value.justifyContent === "center",
                        onClick: y[50] || (y[50] = (k) => St("justifyContent", "center")),
                        title: "主轴居中"
                      }, "居中", 10, by),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && Dt.value && q.value.justifyContent === "space-between" }]),
                        disabled: !L.value || !Dt.value,
                        "aria-pressed": L.value && Dt.value && q.value.justifyContent === "space-between",
                        onClick: y[51] || (y[51] = (k) => St("justifyContent", "space-between")),
                        title: "两端对齐"
                      }, "两端", 10, xy)
                    ]),
                    P("div", Cy, [
                      P(
                        "span",
                        {
                          class: D([p.$style.inspectorLabel])
                        },
                        "间距",
                        2
                        /* CLASS */
                      ),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && mt.value && q.value.gap === 0 }]),
                        disabled: !L.value || !mt.value,
                        "aria-pressed": L.value && mt.value && q.value.gap === 0,
                        onClick: y[52] || (y[52] = (k) => St("gap", 0))
                      }, "0", 10, wy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && mt.value && q.value.gap === 8 }]),
                        disabled: !L.value || !mt.value,
                        "aria-pressed": L.value && mt.value && q.value.gap === 8,
                        onClick: y[53] || (y[53] = (k) => St("gap", 8))
                      }, "8", 10, Sy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && mt.value && q.value.gap === 16 }]),
                        disabled: !L.value || !mt.value,
                        "aria-pressed": L.value && mt.value && q.value.gap === 16,
                        onClick: y[54] || (y[54] = (k) => St("gap", 16))
                      }, "16", 10, Dy),
                      P("button", {
                        type: "button",
                        class: D([p.$style.optionPill, { [p.$style.isSelected]: L.value && mt.value && q.value.gap === 24 }]),
                        disabled: !L.value || !mt.value,
                        "aria-pressed": L.value && mt.value && q.value.gap === 24,
                        onClick: y[55] || (y[55] = (k) => St("gap", 24))
                      }, "24", 10, Ey)
                    ])
                  ],
                  2
                  /* CLASS */
                ),
                P(
                  "span",
                  {
                    class: D([p.$style.inspectorDivider]),
                    role: "separator",
                    "aria-orientation": "vertical"
                  },
                  null,
                  2
                  /* CLASS */
                ),
                bt(" 内置过渡动画样式选择框（定宽常驻占位） "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup, "animation-picker-group"]),
                    role: "group",
                    "aria-label": "过渡动画"
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.inspectorLabel])
                      },
                      st(ot(ft)("designPreview.animation") || "过渡动画"),
                      3
                      /* TEXT, CLASS */
                    ),
                    Ia(ot(ps), {
                      modelValue: q.value.animationPreset,
                      options: Uu.value,
                      disabled: !L.value,
                      variant: "popup",
                      size: "sm",
                      panelWidth: "content",
                      triggerClass: "h-6 w-[144px] px-2 text-[11px] shrink-0 overflow-hidden border border-[var(--file-line,var(--lx-border-subtle))] bg-[var(--file-bg,var(--lx-surface))]",
                      label: ot(ft)("designPreview.animation") || "过渡动画",
                      "onUpdate:modelValue": y[56] || (y[56] = (k) => fo(k))
                    }, null, 8, ["modelValue", "options", "disabled", "label"]),
                    Ia(ot(ps), {
                      modelValue: q.value.animationDuration,
                      options: Ku,
                      disabled: !L.value || q.value.animationPreset === "none",
                      variant: "popup",
                      size: "sm",
                      panelWidth: "content",
                      triggerClass: "h-6 w-[62px] px-2 text-[11px] shrink-0 overflow-hidden border border-[var(--file-line,var(--lx-border-subtle))] bg-[var(--file-bg,var(--lx-surface))]",
                      label: ot(ft)("designPreview.animDuration") || "动画时长",
                      "onUpdate:modelValue": y[57] || (y[57] = (k) => fo(q.value.animationPreset, Number(k)))
                    }, null, 8, ["modelValue", "disabled", "label"]),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill]),
                      disabled: !L.value || q.value.animationPreset === "none",
                      onClick: Au
                    }, st(ot(ft)("designPreview.animReplay") || "预览动画"), 11, Py)
                  ],
                  2
                  /* CLASS */
                ),
                bt(" 图层与元素操作（固定靠右） "),
                P(
                  "div",
                  {
                    class: D([p.$style.inspectorGroup, p.$style.inspectorActionsEnd]),
                    role: "group",
                    "aria-label": "元素图层操作"
                  },
                  [
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill]),
                      disabled: !L.value,
                      onClick: y[58] || (y[58] = (k) => go("up")),
                      title: ot(ft)("designPreview.moveLayerUp") || "上移一层",
                      "aria-label": "上移一层"
                    }, "↑", 10, My),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill]),
                      disabled: !L.value,
                      onClick: y[59] || (y[59] = (k) => go("down")),
                      title: ot(ft)("designPreview.moveLayerDown") || "下移一层",
                      "aria-label": "下移一层"
                    }, "↓", 10, Ty),
                    P("button", {
                      type: "button",
                      class: D([p.$style.optionPill]),
                      disabled: !L.value,
                      onClick: po,
                      title: `${ot(ft)("designPreview.duplicateElement") || "复制组件"} (Ctrl+D)`
                    }, st(ot(ft)("designPreview.duplicateElement") || "复制"), 11, ky),
                    P("button", {
                      type: "button",
                      class: D([p.$style.btnDeleteElement]),
                      disabled: !L.value,
                      onClick: vo,
                      title: `${ot(ft)("designPreview.deleteElement") || "删除元素"} (Del / Backspace)`
                    }, st(ot(ft)("designPreview.deleteElement") || "删除元素"), 11, Ry)
                  ],
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )) : bt("v-if", !0),
        bt(" 源码视图 "),
        _.value && C.value ? (at(), lt(
          "div",
          {
            key: 1,
            class: D([p.$style.codeEditorPane])
          },
          [
            ze(P(
              "textarea",
              {
                "onUpdate:modelValue": y[60] || (y[60] = (k) => w.value = k),
                class: D([p.$style.codeEditorTextarea]),
                spellcheck: "false"
              },
              null,
              2
              /* CLASS */
            ), [
              [Wn, w.value]
            ]),
            P(
              "div",
              {
                class: D([p.$style.codeEditorFooter])
              },
              [
                P(
                  "button",
                  {
                    type: "button",
                    class: D([p.$style.btnSecondaryAction]),
                    onClick: y[61] || (y[61] = (k) => C.value = !1)
                  },
                  st(ot(ft)("designPreview.cancel") || "取消"),
                  3
                  /* TEXT, CLASS */
                ),
                P(
                  "button",
                  {
                    type: "button",
                    class: D([p.$style.btnPrimaryAction]),
                    onClick: Iu
                  },
                  st(ot(ft)("designPreview.applyCode") || "应用到画布"),
                  3
                  /* TEXT, CLASS */
                )
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )) : bt("v-if", !0),
        bt(" 可视化设计画布主区域 + 右侧版本/评论抽屉 "),
        ze(P(
          "div",
          {
            class: D([p.$style.canvasSplitBody])
          },
          [
            P(
              "div",
              {
                class: D([p.$style.canvasViewport, { [p.$style.isDraggingOver]: B.value }]),
                onDragover: y[63] || (y[63] = Re((k) => B.value = !0, ["prevent"])),
                onDragleave: y[64] || (y[64] = Re((k) => B.value = !1, ["prevent"])),
                onDrop: Re(Yu, ["prevent"])
              },
              [
                Pt.value ? (at(), lt(
                  "div",
                  {
                    key: 0,
                    class: D([p.$style.canvasToast, Ht.value])
                  },
                  [
                    P(
                      "span",
                      {
                        class: D([p.$style.canvasToastText])
                      },
                      st(Pt.value.message),
                      3
                      /* TEXT, CLASS */
                    ),
                    P(
                      "button",
                      {
                        type: "button",
                        class: D([p.$style.canvasToastClose]),
                        "aria-label": "关闭提示",
                        onClick: fe
                      },
                      " × ",
                      2
                      /* CLASS */
                    )
                  ],
                  2
                  /* CLASS */
                )) : bt("v-if", !0),
                bt(" 空状态：文件选择 + 预设模板 + 粘贴 HTML "),
                ze(P(
                  "div",
                  {
                    class: D([p.$style.emptyWorkspace])
                  },
                  [
                    P(
                      "div",
                      {
                        class: D([p.$style.emptyUploadCard]),
                        onClick: Ma
                      },
                      [
                        P(
                          "div",
                          {
                            class: D([p.$style.uploadIconCircle])
                          },
                          [...y[87] || (y[87] = [
                            P(
                              "svg",
                              {
                                class: "w-7 h-7",
                                fill: "none",
                                viewBox: "0 0 24 24",
                                stroke: "currentColor"
                              },
                              [
                                P("path", {
                                  "stroke-linecap": "round",
                                  "stroke-linejoin": "round",
                                  "stroke-width": "1.8",
                                  d: "M9 13h6m-3-3v6m5 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z"
                                })
                              ],
                              -1
                              /* CACHED */
                            )
                          ])],
                          2
                          /* CLASS */
                        ),
                        P(
                          "h3",
                          $y,
                          st(ot(ft)("designPreview.emptyTitle") || "开始你的可视化设计原型"),
                          1
                          /* TEXT */
                        ),
                        P(
                          "p",
                          Iy,
                          st(ot(ft)("designPreview.emptyDesc") || "拖入或选择本地 .html 文件，或直接从下方预设模板 / 粘贴代码起步"),
                          1
                          /* TEXT */
                        ),
                        P("div", Oy, [
                          P(
                            "button",
                            {
                              type: "button",
                              class: D([p.$style.uploadCtaBtn])
                            },
                            st(ot(ft)("designPreview.openFile") || "选择 HTML 文件"),
                            3
                            /* TEXT, CLASS */
                          ),
                          P(
                            "button",
                            {
                              type: "button",
                              class: D([p.$style.btnSecondaryAction]),
                              onClick: y[62] || (y[62] = Re((k) => X.value = !0, ["stop"]))
                            },
                            st(ot(ft)("designPreview.pasteHtml") || "粘贴 HTML"),
                            3
                            /* TEXT, CLASS */
                          )
                        ])
                      ],
                      2
                      /* CLASS */
                    ),
                    P(
                      "div",
                      {
                        class: D([p.$style.starterTemplatesSection])
                      },
                      [
                        P(
                          "div",
                          {
                            class: D([p.$style.starterTemplatesTitle])
                          },
                          st(ot(ft)("designPreview.startFromTemplate") || "从预设模板起步"),
                          3
                          /* TEXT, CLASS */
                        ),
                        P(
                          "div",
                          {
                            class: D([p.$style.starterTemplatesGrid])
                          },
                          [
                            (at(!0), lt(
                              le,
                              null,
                              Se(ot(_p), (k) => (at(), lt("button", {
                                key: k.id,
                                type: "button",
                                class: D([p.$style.starterTemplateCard]),
                                onClick: (H) => Hu(k)
                              }, [
                                P(
                                  "span",
                                  {
                                    class: D([p.$style.starterTemplateName])
                                  },
                                  st(ot(ft)(k.titleKey) || k.id),
                                  3
                                  /* TEXT, CLASS */
                                ),
                                P(
                                  "span",
                                  {
                                    class: D([p.$style.starterTemplateDesc])
                                  },
                                  st(ot(ft)(k.descKey) || ""),
                                  3
                                  /* TEXT, CLASS */
                                )
                              ], 10, Ay))),
                              128
                              /* KEYED_FRAGMENT */
                            ))
                          ],
                          2
                          /* CLASS */
                        )
                      ],
                      2
                      /* CLASS */
                    )
                  ],
                  2
                  /* CLASS */
                ), [
                  [Yn, !_.value]
                ]),
                bt(" Iframe 沙箱画板 "),
                ze(P(
                  "div",
                  {
                    class: D([p.$style.artboardIframeWrapper]),
                    style: Vn({
                      width: A.value,
                      transform: W.value !== 1 ? `scale(${W.value})` : void 0,
                      transformOrigin: "top center"
                    })
                  },
                  [
                    P(
                      "iframe",
                      {
                        ref_key: "iframeRef",
                        ref: v,
                        class: D([p.$style.artboardIframe]),
                        title: "Design Artboard",
                        sandbox: "allow-scripts allow-same-origin allow-modals"
                      },
                      null,
                      2
                      /* CLASS */
                    )
                  ],
                  6
                  /* CLASS, STYLE */
                ), [
                  [Yn, _.value && !G.value]
                ]),
                bt(" 双端并排对比画板 "),
                _.value && G.value ? (at(), lt(
                  "div",
                  {
                    key: 1,
                    class: D([p.$style.compareViewportsGrid])
                  },
                  [
                    P(
                      "div",
                      {
                        class: D([p.$style.comparePane, p.$style.comparePaneDesktop])
                      },
                      [
                        P(
                          "div",
                          {
                            class: D([p.$style.comparePaneHeader])
                          },
                          "桌面端 · 1280px",
                          2
                          /* CLASS */
                        ),
                        P("iframe", {
                          class: D([p.$style.compareIframe]),
                          title: "Desktop Compare Preview",
                          sandbox: "allow-scripts allow-same-origin",
                          srcdoc: N.value
                        }, null, 10, _y)
                      ],
                      2
                      /* CLASS */
                    ),
                    P(
                      "div",
                      {
                        class: D([p.$style.comparePane, p.$style.comparePaneMobile])
                      },
                      [
                        P(
                          "div",
                          {
                            class: D([p.$style.comparePaneHeader])
                          },
                          "移动端 · 390px",
                          2
                          /* CLASS */
                        ),
                        P("iframe", {
                          class: D([p.$style.compareIframe]),
                          title: "Mobile Compare Preview",
                          sandbox: "allow-scripts allow-same-origin",
                          srcdoc: N.value
                        }, null, 10, By)
                      ],
                      2
                      /* CLASS */
                    )
                  ],
                  2
                  /* CLASS */
                )) : bt("v-if", !0)
              ],
              34
              /* CLASS, NEED_HYDRATION */
            ),
            _.value && Z.value === "outline" ? (at(), br(nm, {
              key: 0,
              nodes: vt.value,
              selectedSelector: Ta.value,
              onSelect: ed,
              onMove: rd,
              onToggleVisibility: nd,
              onRemove: ad,
              onClose: y[65] || (y[65] = (k) => Z.value = "none")
            }, null, 8, ["nodes", "selectedSelector"])) : bt("v-if", !0),
            _.value && Z.value === "versions" ? (at(), br(Fg, {
              key: 1,
              versions: ot(ge).versions.value,
              currentHtml: Ju.value,
              onClose: y[66] || (y[66] = (k) => Z.value = "none"),
              onRestore: Qu
            }, null, 8, ["versions", "currentHtml"])) : bt("v-if", !0),
            _.value && Z.value === "comments" ? (at(), br(Th, {
              key: 2,
              comments: ot(zt).comments.value,
              selectedLabel: ho.value,
              selectedSelector: Ta.value,
              commentMode: ot(zt).commentMode.value,
              onClose: y[67] || (y[67] = (k) => kt("comments")),
              onToggleMode: y[68] || (y[68] = (k) => ot(zt).commentMode.value = !ot(zt).commentMode.value),
              onAddComment: id,
              onFocusSelector: td,
              onToggleResolve: ot(zt).toggleResolve,
              onRemoveComment: ot(zt).removeComment,
              onResolveAll: ot(zt).resolveAll,
              onSubmitAll: vd
            }, null, 8, ["comments", "selectedLabel", "selectedSelector", "commentMode", "onToggleResolve", "onRemoveComment", "onResolveAll"])) : bt("v-if", !0),
            _.value && Z.value === "tweaks" ? (at(), br(u0, {
              key: 3,
              tweakVars: Mt.value,
              tweakValues: Q.value,
              injectProjectTokens: ut.value,
              customTokens: Tt.value,
              onClose: y[69] || (y[69] = (k) => Z.value = "none"),
              onUpdateTweak: ld,
              "onUpdate:injectProjectTokens": y[70] || (y[70] = (k) => ut.value = k),
              "onUpdate:customTokens": y[71] || (y[71] = (k) => Tt.value = k),
              onAskAiExposeTweaks: ud
            }, null, 8, ["tweakVars", "tweakValues", "injectProjectTokens", "customTokens"])) : bt("v-if", !0)
          ],
          2
          /* CLASS */
        ), [
          [Yn, !C.value]
        ]),
        Ia(A0, {
          visible: yt.value,
          variantPaths: od.value,
          sessionId: En.value,
          onClose: y[72] || (y[72] = (k) => yt.value = !1),
          onPick: dd,
          onGenerate: mo
        }, null, 8, ["visible", "variantPaths", "sessionId"]),
        bt(" 底部 DOM 面包屑与 AI 协同设计指令栏 "),
        _.value && !C.value ? (at(), lt(
          "div",
          {
            key: 2,
            class: D([p.$style.designBottomDock])
          },
          [
            R.value.length > 0 ? (at(), lt(
              "div",
              {
                key: 0,
                class: D([p.$style.breadcrumbBar])
              },
              [
                (at(!0), lt(
                  le,
                  null,
                  Se(R.value, (k, H) => (at(), lt(
                    le,
                    {
                      key: `${k.label}-${H}`
                    },
                    [
                      H > 0 ? (at(), lt(
                        "span",
                        {
                          key: 0,
                          class: D([p.$style.breadcrumbSep])
                        },
                        "›",
                        2
                        /* CLASS */
                      )) : bt("v-if", !0),
                      P("button", {
                        type: "button",
                        class: D([p.$style.breadcrumbNode, { [p.$style.isCurrent]: H === R.value.length - 1 }]),
                        onClick: (dt) => Nu(H)
                      }, st(k.label), 11, zy)
                    ],
                    64
                    /* STABLE_FRAGMENT */
                  ))),
                  128
                  /* KEYED_FRAGMENT */
                ))
              ],
              2
              /* CLASS */
            )) : bt("v-if", !0),
            P(
              "div",
              {
                class: D([p.$style.aiPromptBar])
              },
              [
                P(
                  "span",
                  {
                    class: D([p.$style.aiTargetBadge])
                  },
                  st(Zu.value),
                  3
                  /* TEXT, CLASS */
                ),
                ze(P("input", {
                  "onUpdate:modelValue": y[73] || (y[73] = (k) => U.value = k),
                  type: "text",
                  class: D([p.$style.aiPromptInput]),
                  placeholder: ot(ft)("designPreview.aiPromptPlaceholder") || "向 AI 描述设计修改...",
                  onKeydown: y[74] || (y[74] = Ts(Re((k) => Mn(), ["prevent"]), ["enter"]))
                }, null, 42, Gy), [
                  [Wn, U.value]
                ]),
                P(
                  "label",
                  {
                    class: D([p.$style.aiSnapshotToggle]),
                    title: "发送指令时自动附带当前画布截图给 AI"
                  },
                  [
                    ze(P(
                      "input",
                      {
                        "onUpdate:modelValue": y[75] || (y[75] = (k) => F.value = k),
                        type: "checkbox"
                      },
                      null,
                      512
                      /* NEED_PATCH */
                    ), [
                      [hd, F.value]
                    ]),
                    y[88] || (y[88] = P(
                      "span",
                      null,
                      "附图",
                      -1
                      /* CACHED */
                    ))
                  ],
                  2
                  /* CLASS */
                ),
                P("button", {
                  type: "button",
                  class: D([p.$style.btnPrimaryAction]),
                  disabled: !U.value.trim(),
                  onClick: y[76] || (y[76] = (k) => Mn())
                }, st(ot(ft)("designPreview.aiSendToChat") || "发送到对话"), 11, Ny)
              ],
              2
              /* CLASS */
            ),
            P(
              "div",
              {
                class: D([p.$style.aiSuggestionRow])
              },
              [
                (at(!0), lt(
                  le,
                  null,
                  Se(ot(zp), (k) => (at(), lt("button", {
                    key: k,
                    type: "button",
                    class: D([p.$style.aiSuggestionChip]),
                    onClick: (H) => Mn(k)
                  }, st(k), 11, Ly))),
                  128
                  /* KEYED_FRAGMENT */
                ))
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )) : bt("v-if", !0),
        bt(" 粘贴 HTML 弹窗 "),
        X.value ? (at(), lt(
          "div",
          {
            key: 3,
            class: D([p.$style.pasteModalBackdrop]),
            onClick: y[79] || (y[79] = Re((k) => X.value = !1, ["self"]))
          },
          [
            P(
              "div",
              {
                class: D([p.$style.pasteModalCard])
              },
              [
                P(
                  "div",
                  {
                    class: D([p.$style.pasteModalHeader])
                  },
                  st(ot(ft)("designPreview.pasteHtml") || "粘贴 HTML"),
                  3
                  /* TEXT, CLASS */
                ),
                ze(P("textarea", {
                  "onUpdate:modelValue": y[77] || (y[77] = (k) => V.value = k),
                  class: D([p.$style.pasteModalTextarea]),
                  placeholder: ot(ft)("designPreview.pasteHtmlPlaceholder") || "在此粘贴完整 HTML 或页面片段..."
                }, null, 10, Fy), [
                  [Wn, V.value]
                ]),
                P(
                  "div",
                  {
                    class: D([p.$style.pasteModalActions])
                  },
                  [
                    P(
                      "button",
                      {
                        type: "button",
                        class: D([p.$style.btnSecondaryAction]),
                        onClick: y[78] || (y[78] = (k) => X.value = !1)
                      },
                      st(ot(ft)("designPreview.cancel") || "取消"),
                      3
                      /* TEXT, CLASS */
                    ),
                    P("button", {
                      type: "button",
                      class: D([p.$style.btnPrimaryAction]),
                      disabled: !V.value.trim(),
                      onClick: Vu
                    }, st(ot(ft)("designPreview.applyCode") || "应用到画布"), 11, Hy)
                  ],
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )) : bt("v-if", !0),
        (at(), br(gd, { to: "body" }, [
          j.value ? (at(), lt(
            "div",
            {
              key: 0,
              ref_key: "insertMenuRef",
              ref: u,
              class: D([p.$style.designFloatingMenu]),
              role: "menu",
              "aria-label": "插入组件",
              style: Vn(f.value)
            },
            [
              (at(!0), lt(
                le,
                null,
                Se(ot(Bp), (k) => (at(), lt("button", {
                  key: k.id,
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: (H) => _u(k)
                }, st(ot(ft)(k.labelKey) || k.id), 11, Vy))),
                128
                /* KEYED_FRAGMENT */
              ))
            ],
            6
            /* CLASS, STYLE */
          )) : bt("v-if", !0),
          ct.value ? (at(), lt(
            "div",
            {
              key: 1,
              ref_key: "exportMenuRef",
              ref: d,
              class: D([p.$style.designFloatingMenu]),
              role: "menu",
              "aria-label": "方案与导出",
              style: Vn(c.value)
            },
            [
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: mo
                },
                "生成 3 个对比方案",
                2
                /* CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: y[80] || (y[80] = (k) => {
                    ct.value = !1, yt.value = !0;
                  })
                },
                "打开方案对比",
                2
                /* CLASS */
              ),
              P(
                "div",
                {
                  class: D([p.$style.floatingMenuDivider]),
                  role: "separator"
                },
                null,
                2
                /* CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: ju
                },
                st(rt.value ? ot(ft)("designPreview.copiedHtml") || "已复制 HTML" : ot(ft)("designPreview.copyHtml") || "复制 HTML"),
                3
                /* TEXT, CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: qu
                },
                st(ot(ft)("designPreview.exportHtml") || "导出 HTML"),
                3
                /* TEXT, CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: fd
                },
                "导出 PNG 图片",
                2
                /* CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: cd
                },
                "打印 / 导出 PDF",
                2
                /* CLASS */
              ),
              P(
                "div",
                {
                  class: D([p.$style.floatingMenuDivider]),
                  role: "separator"
                },
                null,
                2
                /* CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: y[81] || (y[81] = (k) => yo("vue"))
                },
                "交接为 Vue 组件",
                2
                /* CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem]),
                  onClick: y[82] || (y[82] = (k) => yo("react"))
                },
                "交接为 React 组件",
                2
                /* CLASS */
              ),
              P(
                "div",
                {
                  class: D([p.$style.floatingMenuDivider]),
                  role: "separator"
                },
                null,
                2
                /* CLASS */
              ),
              P(
                "button",
                {
                  type: "button",
                  role: "menuitem",
                  class: D([p.$style.insertMenuItem, p.$style.isDanger]),
                  onClick: Xu
                },
                st(ot(ft)("designPreview.clearCanvas") || "清空画布"),
                3
                /* TEXT, CLASS */
              )
            ],
            6
            /* CLASS, STYLE */
          )) : bt("v-if", !0)
        ]))
      ],
      2
      /* CLASS */
    ));
  }
}), Xy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-canvas-container-TdSHz", jy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-top-bar-D2Xpb", qy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-inspector-bar-JPWLt", Uy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-inspector-disabled-BXgd9", Ky = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-inspector-label-y7C3n", Zy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-inspector-row-J-8ux", Jy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-inspector-group-jMDYw", Qy = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-inspector-actions-end-YMC94", t1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-color-picker-ijIZk", e1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-color-presets-euWAi", r1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-preset-btn-af3bA", n1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-option-pill-ikN0D", a1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-selected-tlUtt", i1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-font-size-input--ZJDN", o1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-inspector-divider-YD7o3", s1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-toolbar-divider-DvE6i", l1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-selection-status-AbBp-", u1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-status-text-LP-Lo", d1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-active-A4tz5", c1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-status-dot-fJswD", f1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-actions-EEVW-", v1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-empty-actions-A9hG8", p1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-toolbar-inline-group-4iAY9", g1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-export-menu-group-g9Wo5", h1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-mode-switch-q5apg", m1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-undo-redo-group-fDe-l", y1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-undo-redo-btn-ndhcd", b1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-floating-menu-bBFse", x1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-floating-menu-divider-qkZ-J", C1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-insert-menu-item-4B6Nj", w1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-danger-MJ7Ws", S1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-btn-delete-element-0lVh-", D1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-device-switch-7ifrM", E1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-zoom-switch-bTDAc", P1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-btn-primary-action-pH2V2", M1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-btn-secondary-action-Ma5l3", T1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-drawer-active-cXBRO", k1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-btn-counter-action-n14Lk", R1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-action-count-badge-ZRskB", $1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-canvas-split-body-w6Cc7", I1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-doc-status-vc336", O1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-dirty-OFdPR", A1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-saved-t4jVZ", _1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-agent-jVTI0", B1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-error-ZPe3x", z1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-canvas-toast-xvHCk", G1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-canvas-toast-text-Vyt75", N1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-canvas-toast-close-6DAbK", L1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-canvas-viewport-Odcp9", F1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-dragging-over-VS-wE", H1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-empty-workspace-8TLJk", V1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-empty-upload-card-3jzNo", W1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-upload-icon-circle-VKdqa", Y1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-upload-cta-btn-ymZ3e", X1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-starter-templates-section-Dwctm", j1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-starter-templates-title-FfU21", q1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-starter-templates-grid-EvXO2", U1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-starter-template-card-Z5-fQ", K1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-starter-template-name-1NLdU", Z1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-starter-template-desc-9LxMd", J1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-artboard-iframe-wrapper-i3LD8", Q1 = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-artboard-iframe-md9aw", tb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-code-editor-pane-lcVvx", eb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-code-editor-textarea-3EFLZ", rb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-code-editor-footer-5iBbS", nb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-design-bottom-dock--u-VK", ab = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-breadcrumb-bar-LXUb2", ib = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-breadcrumb-sep-dsJ-z", ob = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-breadcrumb-node-cM2pz", sb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-is-current-6o-Dg", lb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-ai-prompt-bar-nN6aA", ub = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-ai-target-badge-1xMvz", db = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-ai-prompt-input-GtaoS", cb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-ai-snapshot-toggle-XlGnw", fb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-ai-suggestion-row-qSW5T", vb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-ai-suggestion-chip-JlOCM", pb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-paste-modal-backdrop-xFn4l", gb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-paste-modal-card-9beva", hb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-paste-modal-header-3xo-9", mb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-paste-modal-textarea-CzDfG", yb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-paste-modal-actions-o-xCq", bb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-compare-viewports-grid-xuR0z", xb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-compare-pane-WjO6H", Cb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-compare-pane-desktop-X8nDT", wb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-compare-pane-mobile-tAGH5", Sb = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-compare-pane-header-mXkCH", Db = "lx-DesignCanvasPreview-vue-vue-type-style-index-0-lang-module-compare-iframe-MItVJ", Eb = {
  designCanvasContainer: Xy,
  designTopBar: jy,
  designInspectorBar: qy,
  isInspectorDisabled: Uy,
  inspectorLabel: Ky,
  inspectorRow: Zy,
  inspectorGroup: Jy,
  inspectorActionsEnd: Qy,
  colorPicker: t1,
  colorPresets: e1,
  presetBtn: r1,
  optionPill: n1,
  isSelected: a1,
  fontSizeInput: i1,
  inspectorDivider: o1,
  toolbarDivider: s1,
  selectionStatus: l1,
  statusText: u1,
  isActive: d1,
  statusDot: c1,
  designActions: f1,
  isEmptyActions: v1,
  toolbarInlineGroup: p1,
  exportMenuGroup: g1,
  modeSwitch: h1,
  undoRedoGroup: m1,
  undoRedoBtn: y1,
  designFloatingMenu: b1,
  floatingMenuDivider: x1,
  insertMenuItem: C1,
  isDanger: w1,
  btnDeleteElement: S1,
  deviceSwitch: D1,
  zoomSwitch: E1,
  btnPrimaryAction: P1,
  btnSecondaryAction: M1,
  isDrawerActive: T1,
  btnCounterAction: k1,
  actionCountBadge: R1,
  canvasSplitBody: $1,
  designDocStatus: I1,
  isDirty: O1,
  isSaved: A1,
  isAgent: _1,
  isError: B1,
  canvasToast: z1,
  canvasToastText: G1,
  canvasToastClose: N1,
  canvasViewport: L1,
  isDraggingOver: F1,
  emptyWorkspace: H1,
  emptyUploadCard: V1,
  uploadIconCircle: W1,
  uploadCtaBtn: Y1,
  starterTemplatesSection: X1,
  starterTemplatesTitle: j1,
  starterTemplatesGrid: q1,
  starterTemplateCard: U1,
  starterTemplateName: K1,
  starterTemplateDesc: Z1,
  artboardIframeWrapper: J1,
  artboardIframe: Q1,
  codeEditorPane: tb,
  codeEditorTextarea: eb,
  codeEditorFooter: rb,
  designBottomDock: nb,
  breadcrumbBar: ab,
  breadcrumbSep: ib,
  breadcrumbNode: ob,
  isCurrent: sb,
  aiPromptBar: lb,
  aiTargetBadge: ub,
  aiPromptInput: db,
  aiSnapshotToggle: cb,
  aiSuggestionRow: fb,
  aiSuggestionChip: vb,
  pasteModalBackdrop: pb,
  pasteModalCard: gb,
  pasteModalHeader: hb,
  pasteModalTextarea: mb,
  pasteModalActions: yb,
  compareViewportsGrid: bb,
  comparePane: xb,
  comparePaneDesktop: Cb,
  comparePaneMobile: wb,
  comparePaneHeader: Sb,
  compareIframe: Db
}, Pb = {
  $style: Eb
}, Mb = /* @__PURE__ */ Ve(Yy, [["__cssModules", Pb]]), so = "design-prototype", Tb = "design-prototype-canvas", kb = "design-prototype-canvas-layer", Rb = "design-prototype-new-tab-card", ku = "M9.53 16.122a3 3 0 0 0-5.78 1.128 2.25 2.25 0 0 1-2.4 2.245 4.5 4.5 0 0 0 8.4-2.245c0-.399-.078-.78-.22-1.128Zm0 0a16 16 0 0 0 3.388-1.62m-5.043-.025a16 16 0 0 1 1.622-3.39m3.42 3.42a16 16 0 0 0 4.764-4.648l3.876-5.814a1.151 1.151 0 0 0-1.597-1.597L14.146 6.32a16 16 0 0 0-4.649 4.763m3.42 3.42a6.776 6.776 0 0 0-3.42-3.42";
let $b = 0;
function Ru(t, e = {}) {
  const r = e.id ?? `canvas-${++$b}`;
  return t.previewTabs.open({
    id: r,
    title: e.fileName ? `设计原型 · ${e.fileName}` : "设计原型",
    iconPath: ku,
    data: { fileName: e.fileName, initialContent: e.initialContent },
    replaceKey: e.replaceKey
  });
}
const Ib = /* @__PURE__ */ Qe({
  __name: "DesignCanvasLayer",
  props: {
    isDark: { type: Boolean },
    sessionId: {},
    activeTabKey: {},
    tabs: {},
    actions: {},
    ensureSession: { type: Function }
  },
  setup(t) {
    const e = t, r = Ft(
      () => e.tabs.filter((i) => i.pluginId === so)
    );
    function n(i) {
      return i.data ?? {};
    }
    function a(i) {
      e.actions.sendToChat(i);
    }
    return (i, o) => (at(), lt(
      "div",
      {
        class: D(i.$style.layer)
      },
      [
        (at(!0), lt(
          le,
          null,
          Se(r.value, (s) => ze((at(), br(Mb, {
            key: s.key,
            active: s.key === e.activeTabKey,
            initialContent: n(s).initialContent,
            initialFileName: n(s).fileName,
            sessionId: e.sessionId,
            ensureSession: e.ensureSession,
            onSendToChat: a
          }, null, 8, ["active", "initialContent", "initialFileName", "sessionId", "ensureSession"])), [
            [Yn, s.key === e.activeTabKey]
          ])),
          128
          /* KEYED_FRAGMENT */
        ))
      ],
      2
      /* CLASS */
    ));
  }
}), Ob = "lx-DesignCanvasLayer-vue-vue-type-style-index-0-lang-module-layer-yfO8j", Ab = {
  layer: Ob
}, _b = {
  $style: Ab
}, Bb = /* @__PURE__ */ Ve(Ib, [["__cssModules", _b]]), zb = "lx-DesignCanvasStage-vue-vue-type-style-index-0-lang-module-stage-vhssJ", Gb = {
  stage: zb
}, Nb = {};
function Lb(t, e) {
  return at(), lt(
    le,
    null,
    [
      bt(" 内容区的占位：真正的画布挂在常驻层（overlay）上，这里只占住槽位、把高度撑起来 "),
      P(
        "div",
        {
          class: D(t.$style.stage),
          "data-testid": "design-prototype-stage"
        },
        null,
        2
        /* CLASS */
      )
    ],
    2112
    /* STABLE_FRAGMENT, DEV_ROOT_FRAGMENT */
  );
}
const Fb = {
  $style: Gb
}, Hb = /* @__PURE__ */ Ve(Nb, [["render", Lb], ["__cssModules", Fb]]), Vb = {
  viewBox: "0 0 24 24",
  fill: "none",
  stroke: "currentColor",
  "stroke-width": "1.7",
  "aria-hidden": "true"
}, Wb = ["d"], Yb = /* @__PURE__ */ Qe({
  __name: "NewTabCard",
  props: {
    isDark: { type: Boolean },
    tabId: {}
  },
  setup(t) {
    const e = t;
    function r() {
      const n = { replaceKey: e.tabId ? `new:${e.tabId}` : void 0 };
      Ru(Tr(), n);
    }
    return (n, a) => (at(), lt(
      "button",
      {
        type: "button",
        class: D(n.$style.card),
        "data-testid": "new-tab-open-design",
        title: "设计原型：打开画布编辑 HTML 并落盘到工作区",
        onClick: r
      },
      [
        P(
          "span",
          {
            class: D(n.$style.icon)
          },
          [
            (at(), lt("svg", Vb, [
              P("path", {
                "stroke-linecap": "round",
                "stroke-linejoin": "round",
                d: ot(ku)
              }, null, 8, Wb)
            ]))
          ],
          2
          /* CLASS */
        ),
        P(
          "span",
          {
            class: D(n.$style.meta)
          },
          [
            P(
              "span",
              {
                class: D(n.$style.title)
              },
              "设计原型",
              2
              /* CLASS */
            ),
            P(
              "span",
              {
                class: D(n.$style.desc)
              },
              "在画布上选中组件、改样式，保存到工作区后交给 AI 继续迭代",
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        )
      ],
      2
      /* CLASS */
    ));
  }
}), Xb = "lx-NewTabCard-vue-vue-type-style-index-0-lang-module-card-I1qp3", jb = "lx-NewTabCard-vue-vue-type-style-index-0-lang-module-icon--xTT8", qb = "lx-NewTabCard-vue-vue-type-style-index-0-lang-module-meta-okeyM", Ub = "lx-NewTabCard-vue-vue-type-style-index-0-lang-module-title-ao0y7", Kb = "lx-NewTabCard-vue-vue-type-style-index-0-lang-module-desc-oH--4", Zb = {
  card: Xb,
  icon: jb,
  meta: qb,
  title: Ub,
  desc: Kb
}, Jb = {
  $style: Zb
}, Qb = /* @__PURE__ */ Ve(Yb, [["__cssModules", Jb]]), tx = Object.freeze({ pluginId: so }), ex = null;
function rx(t) {
  return t.tab?.kind === "plugin" && t.tab.pluginId === so;
}
function nx(t, e = {}) {
  return Ru(t, e);
}
function ax(t) {
  Zp(t);
  const e = [
    t.slots.contribute("preview.panel.content", {
      key: Tb,
      priority: 10,
      select: (r) => rx(r) ? tx : ex,
      component: Oa(Hb)
    }),
    // 画布本体挂常驻层：内容区切走就卸载，未保存画稿与撤销栈会跟着丢
    t.slots.contribute("preview.panel.overlay", {
      key: kb,
      priority: 10,
      component: Oa(Bb)
    }),
    t.slots.contribute("preview.newTab.cards", {
      key: Rb,
      priority: 10,
      component: Oa(Qb)
    }),
    t.commands.register({
      key: "design-prototype.open",
      name: "设计原型（插件）",
      desc: "在右侧预览面板打开设计原型画布",
      run: () => {
        nx(t);
      }
    })
  ];
  return () => {
    for (; e.length > 0; ) e.pop()?.();
    t.previewTabs.closeAll(), Jp();
  };
}
export {
  Mu as DESIGN_ANIMATION_PRESETS,
  Qp as DESIGN_DOCUMENT_DIR,
  Bp as DESIGN_QUICK_BLOCKS,
  _p as DESIGN_STARTER_TEMPLATES,
  so as PLUGIN_ID,
  ax as activate,
  Wp as buildDesignAiPrompt,
  Gp as buildDesignAnimationCss,
  Yp as buildDesignCommentsAiPrompt,
  Tu as buildDesignDocumentPath,
  Kp as buildDesignHandoffPrompt,
  xs as buildDesignVariantPaths,
  Up as buildDesignVariantsPrompt,
  Hp as collectDesignOutlineNodes,
  rg as computeDesignVersionDiff,
  ax as default,
  qp as extractDesignSystemTokens,
  ys as extractElementStyleSummary,
  Vp as formatStyleSummary,
  nx as openCanvas,
  Xp as parseDesignTweakVars,
  hs as resolveAnimationCssValue,
  Np as resolveElementBreadcrumb,
  Pr as resolveElementLabel,
  Jr as resolveElementSelector,
  ag as useDesignComments,
  tg as useDesignDocument,
  ng as useDesignVersions
};
