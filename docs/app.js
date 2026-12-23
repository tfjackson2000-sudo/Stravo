(() => {
  const METERS_PER_KM = 1000;
  const METERS_PER_MILE = 1609.344;
  const DEFAULT_GEMINI_MODEL = "gemini-pro-latest";
  const STORAGE_KEYS = {
    runs: "stravo_runs_v1",
    wellness: "stravo_wellness_v1",
    prefs: "stravo_prefs_v1"
  };

  const state = {
    runs: [],
    wellness: [],
    prefs: {
      useMiles: false,
      darkMode: window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches,
      intervalsKey: "",
      athleteName: "",
      lastSyncMs: 0,
      geminiKey: "",
      geminiModel: DEFAULT_GEMINI_MODEL,
      coachMode: "pro",
      profileAge: 0,
      profileSex: "",
      profileMaxHr: 0,
      profileGoal: "",
      profileDays: "",
      profileNotes: "",
      weatherCity: "",
      weatherLat: null,
      weatherLon: null
    },
    period: "year",
    chartMonths: 12,
    feedYear: "all",
    feedSearch: "",
    chat: [],
    isSyncing: false,
    isSendingChat: false,
    charts: {}
  };

  const $ = (id) => document.getElementById(id);

  // ---------- Storage ----------
  function loadState() {
    try {
      const savedPrefs = JSON.parse(localStorage.getItem(STORAGE_KEYS.prefs) || "null");
      if (savedPrefs) state.prefs = { ...state.prefs, ...savedPrefs };
      if (!state.prefs.geminiModel) state.prefs.geminiModel = DEFAULT_GEMINI_MODEL;

      const savedRuns = JSON.parse(localStorage.getItem(STORAGE_KEYS.runs) || "[]");
      if (Array.isArray(savedRuns)) state.runs = savedRuns;

      const savedWell = JSON.parse(localStorage.getItem(STORAGE_KEYS.wellness) || "[]");
      if (Array.isArray(savedWell)) state.wellness = savedWell;
    } catch (e) {
      console.warn("Could not load local storage:", e);
    }
  }

  function savePrefs() {
    localStorage.setItem(STORAGE_KEYS.prefs, JSON.stringify(state.prefs));
  }

  function saveData() {
    state.runs.sort((a, b) => b.startEpoch - a.startEpoch);
    state.wellness.sort((a, b) => (a.date < b.date ? 1 : -1));
    localStorage.setItem(STORAGE_KEYS.runs, JSON.stringify(state.runs));
    localStorage.setItem(STORAGE_KEYS.wellness, JSON.stringify(state.wellness));
  }

  function toast(msg) {
    const el = $("toast");
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(toast._t);
    toast._t = setTimeout(() => el.classList.add("hidden"), 3400);
  }

  // ---------- Formatting ----------
  function distInUnit(meters) {
    return meters / (state.prefs.useMiles ? METERS_PER_MILE : METERS_PER_KM);
  }

  function unitLabel() {
    return state.prefs.useMiles ? "mi" : "km";
  }

  function fmtDistance(meters) {
    const val = distInUnit(meters);
    if (val >= 1000) return `${Math.round(val).toLocaleString()} ${unitLabel()}`;
    return `${val.toFixed(1)} ${unitLabel()}`;
  }

  function fmtPace(secPerUnit) {
    if (!secPerUnit || !isFinite(secPerUnit) || secPerUnit <= 0) return "--:--";
    const total = Math.round(secPerUnit);
    const m = Math.floor(total / 60);
    const s = total % 60;
    return `${m}:${String(s).padStart(2, "0")} /${unitLabel()}`;
  }

  function fmtPaceShort(minPerUnit) {
    if (!minPerUnit || !isFinite(minPerUnit) || minPerUnit <= 0) return "";
    const total = Math.round(minPerUnit * 60);
    const m = Math.floor(total / 60);
    const s = total % 60;
    return `${m}:${String(s).padStart(2, "0")}`;
  }

  function fmtDuration(sec) {
    if (!sec || sec <= 0) return "0m";
    const h = Math.floor(sec / 3600);
    const m = Math.floor((sec % 3600) / 60);
    const s = Math.floor(sec % 60);
    if (h >= 10) return `${h}h ${String(m).padStart(2, "0")}m`;
    if (h > 0) return `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
    return `${m}:${String(s).padStart(2, "0")}`;
  }

  function fmtElevation(meters) {
    if (state.prefs.useMiles) return `${Math.round(meters * 3.28084).toLocaleString()} ft`;
    return `${Math.round(meters).toLocaleString()} m`;
  }

  function fmtHr(bpm) {
    return bpm > 40 ? `${Math.round(bpm)} bpm` : "--";
  }

  function fmtDate(ymd) {
    if (!ymd) return "";
    const d = new Date(ymd + "T12:00:00");
    return d.toLocaleDateString("en-US", { month: "short", day: "numeric", year: "numeric" });
  }

  function fmtTimestamp(ms) {
    if (!ms) return "Never";
    return new Date(ms).toLocaleString("en-US", { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" });
  }

  function hasWeather(r) {
    return r && typeof r.tempC === "number" && r.tempC > -90 && r.tempC < 70;
  }

  function fmtTemp(tempC) {
    if (typeof tempC !== "number" || tempC <= -90 || tempC > 70) return "--";
    if (state.prefs.useMiles) return `${Math.round((tempC * 9) / 5 + 32)}°F`;
    return `${Math.round(tempC)}°C`;
  }

  function fmtWind(windKmh) {
    if (typeof windKmh !== "number" || windKmh < 0) return "--";
    if (state.prefs.useMiles) return `${Math.round(windKmh * 0.621371)} mph`;
    return `${Math.round(windKmh)} km/h`;
  }

  function runEfficiency(r) {
    if (!r.avgHr || r.avgHr <= 40 || !r.movingTime || r.movingTime <= 60 || !r.distance || r.distance <= 100) return 0;
    return r.distance / (r.avgHr * (r.movingTime / 60));
  }

  function runPaceSec(r, useMiles = state.prefs.useMiles) {
    const dist = r.distance / (useMiles ? METERS_PER_MILE : METERS_PER_KM);
    return dist > 0.01 && r.movingTime > 0 ? r.movingTime / dist : 0;
  }

  function todayYmd() {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  }

  function daysAgoYmd(days) {
    const d = new Date();
    d.setDate(d.getDate() - days);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  }

  function mondayOf(ymd) {
    const d = new Date(ymd + "T12:00:00");
    const day = d.getDay();
    const diff = day === 0 ? -6 : 1 - day;
    d.setDate(d.getDate() + diff);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
  }

  function initialsOf(name) {
    const clean = (name || "Stravo Runner").trim();
    const parts = clean.split(/\s+/);
    if (parts.length >= 2) return (parts[0][0] + parts[1][0]).toUpperCase();
    return clean[0].toUpperCase();
  }

  // ---------- Analytics ----------
  function computeSummary(runs) {
    const s = { count: 0, dist: 0, moving: 0, elev: 0, hrSum: 0, hrCount: 0, longest: null, fastest: null, climb: null };
    for (const r of runs) {
      s.count++;
      s.dist += r.distance;
      s.moving += r.movingTime;
      s.elev += r.elevation;
      if (r.avgHr > 40) { s.hrSum += r.avgHr; s.hrCount++; }
      if (!s.longest || r.distance > s.longest.distance) s.longest = r;
      if (r.distance >= 4800 && r.movingTime > 0) {
        if (!s.fastest || runPaceSec(r, false) < runPaceSec(s.fastest, false)) s.fastest = r;
      }
      if (!s.climb || r.elevation > s.climb.elevation) s.climb = r;
    }
    s.avgHr = s.hrCount > 0 ? s.hrSum / s.hrCount : 0;
    const distUnits = distInUnit(s.dist);
    s.avgPaceSec = distUnits > 0.01 && s.moving > 0 ? s.moving / distUnits : 0;
    return s;
  }

  function computePersonalBests(runs) {
    const targets = [
      { label: "5K", minM: 4900, targetM: 5000 },
      { label: "10K", minM: 9800, targetM: 10000 },
      { label: "Half Marathon", minM: 20900, targetM: 21097.5 },
      { label: "Marathon", minM: 41800, targetM: 42195 }
    ];
    const out = [];
    for (const t of targets) {
      let best = null;
      let bestPace = Infinity;
      for (const r of runs) {
        if (r.distance >= t.minM && r.movingTime > 60) {
          const p = runPaceSec(r, false);
          if (p > 150 && p < bestPace) { bestPace = p; best = r; }
        }
      }
      if (best) {
        out.push({
          label: t.label,
          estSec: Math.round(bestPace * (t.targetM / 1000)),
          paceSecPerKm: bestPace,
          run: best
        });
      }
    }
    return out;
  }

  function computeInsights(runs) {
    const d7 = daysAgoYmd(6);
    const d28 = daysAgoYmd(27);
    const d90 = daysAgoYmd(90);
    const d180 = daysAgoYmd(180);
    const today = todayYmd();

    let last7 = 0, last28 = 0, effRecSum = 0, effRecN = 0, effOldSum = 0, effOldN = 0;
    const weeks = new Set();

    for (const r of runs) {
      weeks.add(mondayOf(r.date));
      if (r.date >= d7 && r.date <= today) last7 += r.distance;
      if (r.date >= d28 && r.date <= today) last28 += r.distance;
      const eff = runEfficiency(r);
      if (eff > 0) {
        if (r.date >= d90) { effRecSum += eff; effRecN++; }
        else if (r.date >= d180) { effOldSum += eff; effOldN++; }
      }
    }

    const wkAvg28 = last28 / 4;
    const acwr = wkAvg28 > 500 ? last7 / wkAvg28 : 0;
    const recEff = effRecN > 0 ? effRecSum / effRecN : 0;
    const oldEff = effOldN > 0 ? effOldSum / effOldN : 0;
    const effDeltaPct = recEff > 0 && oldEff > 0 ? ((recEff - oldEff) / oldEff) * 100 : 0;

    // Weekly streaks
    const sortedWks = Array.from(weeks).sort();
    let longest = 0, curRun = 0, prevMs = null;
    for (const wk of sortedWks) {
      const ms = new Date(wk + "T12:00:00").getTime();
      if (prevMs !== null && Math.round((ms - prevMs) / 86400000) === 7) curRun++;
      else curRun = 1;
      if (curRun > longest) longest = curRun;
      prevMs = ms;
    }

    const thisMon = mondayOf(today);
    const prevMon = mondayOf(daysAgoYmd(7));
    let cursor = weeks.has(thisMon) ? thisMon : prevMon;
    let currentStreak = 0;
    while (weeks.has(cursor)) {
      currentStreak++;
      const d = new Date(cursor + "T12:00:00");
      d.setDate(d.getDate() - 7);
      cursor = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
    }

    return { last7, wkAvg28, acwr, recEff, oldEff, effDeltaPct, currentStreak, longestStreak: longest };
  }

  function computeHrZoneComparison(runs) {
    const bands = [
      { label: "Easy (<135 bpm)", min: 40, max: 135, rN: 0, rDist: 0, rSec: 0, oN: 0, oDist: 0, oSec: 0 },
      { label: "Steady (135–149 bpm)", min: 135, max: 150, rN: 0, rDist: 0, rSec: 0, oN: 0, oDist: 0, oSec: 0 },
      { label: "Tempo (150–164 bpm)", min: 150, max: 165, rN: 0, rDist: 0, rSec: 0, oN: 0, oDist: 0, oSec: 0 },
      { label: "Hard (165+ bpm)", min: 165, max: 300, rN: 0, rDist: 0, rSec: 0, oN: 0, oDist: 0, oSec: 0 }
    ];
    const cutoff = daysAgoYmd(90);
    for (const r of runs) {
      if (r.avgHr <= 40 || r.distance < 1500 || r.movingTime <= 60) continue;
      const b = bands.find((x) => r.avgHr >= x.min && r.avgHr < x.max);
      if (!b) continue;
      if (r.date >= cutoff) { b.rN++; b.rDist += r.distance; b.rSec += r.movingTime; }
      else { b.oN++; b.oDist += r.distance; b.oSec += r.movingTime; }
    }
    return bands
      .filter((b) => b.rN > 0 || b.oN > 0)
      .map((b) => ({
        label: b.label,
        recentN: b.rN,
        recentPaceKm: b.rDist > 100 ? b.rSec / (b.rDist / 1000) : 0,
        olderN: b.oN,
        olderPaceKm: b.oDist > 100 ? b.oSec / (b.oDist / 1000) : 0
      }));
  }

  function summarizeWeatherGroup(label, shortLabel, list) {
    const st = { label, shortLabel, count: list.length, avgPaceKm: 0, avgHr: 0, avgEff: 0 };
    if (!list.length) return st;
    let dist = 0, sec = 0, hrSum = 0, hrSec = 0, effSum = 0, effSec = 0;
    for (const r of list) {
      dist += r.distance;
      sec += r.movingTime;
      if (r.avgHr > 40) { hrSum += r.avgHr * r.movingTime; hrSec += r.movingTime; }
      const e = runEfficiency(r);
      if (e > 0) { effSum += e * r.movingTime; effSec += r.movingTime; }
    }
    if (dist > 100) st.avgPaceKm = sec / (dist / 1000);
    if (hrSec > 0) st.avgHr = hrSum / hrSec;
    if (effSec > 0) st.avgEff = effSum / effSec;
    return st;
  }

  function computeWeatherAnalysis(runs) {
    const mi = state.prefs.useMiles;
    const labels = mi ? ["Cold (<46°F)", "Cool/Ideal (46–59°F)", "Mild (59–70°F)", "Warm (>70°F)"]
      : ["Cold (<8°C)", "Cool/Ideal (8–15°C)", "Mild (15–21°C)", "Warm (>21°C)"];
    const shorts = mi ? ["<46°F", "46–59°F", "59–70°F", ">70°F"] : ["<8°C", "8–15°C", "15–21°C", ">21°C"];
    const tGroups = [[], [], [], []];
    const calm = [], windy = [], dry = [], wet = [];
    let count = 0;
    for (const r of runs) {
      if (!hasWeather(r) || r.distance < 1500 || r.movingTime <= 60) continue;
      count++;
      if (r.tempC < 8) tGroups[0].push(r);
      else if (r.tempC < 15) tGroups[1].push(r);
      else if (r.tempC < 21) tGroups[2].push(r);
      else tGroups[3].push(r);
      if (typeof r.windKmh === "number" && r.windKmh >= 0) (r.windKmh >= 20 ? windy : calm).push(r);
      if (typeof r.precipMm === "number" && r.precipMm >= 0) (r.precipMm >= 0.3 ? wet : dry).push(r);
    }
    return {
      count,
      tempBands: tGroups.map((g, i) => summarizeWeatherGroup(labels[i], shorts[i], g)),
      calm: summarizeWeatherGroup(mi ? "Calm (<12 mph)" : "Calm (<20 km/h)", "Calm", calm),
      windy: summarizeWeatherGroup(mi ? "Windy (12+ mph)" : "Windy (20+ km/h)", "Windy", windy),
      dry: summarizeWeatherGroup("Dry", "Dry", dry),
      wet: summarizeWeatherGroup("Rainy", "Rain", wet)
    };
  }

  async function geocodeCity(cityQuery) {
    const url = `https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(cityQuery.trim())}&count=1&language=en&format=json`;
    const resp = await fetch(url);
    if (!resp.ok) throw new Error(`Geocoding HTTP ${resp.status}`);
    const data = await resp.json();
    const hit = data?.results?.[0];
    if (!hit) throw new Error(`Location not found: ${cityQuery}`);
    const label = hit.country ? `${hit.name}, ${hit.country}` : hit.name;
    state.prefs.weatherCity = label;
    state.prefs.weatherLat = hit.latitude;
    state.prefs.weatherLon = hit.longitude;
    savePrefs();
    return label;
  }

  async function enrichWeatherForRuns(cityOverride, onProgress) {
    if (cityOverride && cityOverride.trim()) {
      onProgress?.(`Locating ${cityOverride.trim()}...`);
      await geocodeCity(cityOverride.trim());
    } else if (state.prefs.weatherLat == null || state.prefs.weatherLon == null) {
      if (!state.prefs.weatherCity) return 0;
      onProgress?.(`Locating ${state.prefs.weatherCity}...`);
      await geocodeCity(state.prefs.weatherCity);
    }

    const lat = state.prefs.weatherLat;
    const lon = state.prefs.weatherLon;
    const maxDate = daysAgoYmd(1);
    const byYear = new Map();
    for (const r of state.runs) {
      if (hasWeather(r) || r.date > maxDate) continue;
      const y = r.date.slice(0, 4);
      if (!byYear.has(y)) byYear.set(y, []);
      byYear.get(y).push(r);
    }
    if (!byYear.size) return 0;

    let updated = 0;
    for (const y of Array.from(byYear.keys()).sort()) {
      const list = byYear.get(y);
      const dates = list.map((r) => r.date).sort();
      onProgress?.(`Fetching ${y} weather (${updated} runs matched)...`);
      const url = `https://archive-api.open-meteo.com/v1/archive?latitude=${lat.toFixed(4)}&longitude=${lon.toFixed(4)}&start_date=${dates[0]}&end_date=${dates[dates.length - 1]}&hourly=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,precipitation&wind_speed_unit=kmh&timezone=auto`;
      const resp = await fetch(url);
      if (!resp.ok) continue;
      const json = await resp.json();
      const h = json?.hourly;
      if (!h?.time || !h?.temperature_2m) continue;

      const idxMap = new Map();
      for (let i = 0; i < h.time.length; i++) idxMap.set(h.time[i].slice(0, 13), i);

      for (const r of list) {
        const hr = typeof r.startHour === "number" ? r.startHour : 7;
        const idx = idxMap.get(`${r.date}T${String(hr).padStart(2, "0")}`);
        if (idx === undefined) continue;
        const temp = h.temperature_2m[idx];
        if (temp == null || isNaN(temp)) continue;
        r.tempC = Number(temp);
        r.feelsLikeC = h.apparent_temperature?.[idx] != null ? Number(h.apparent_temperature[idx]) : r.tempC;
        r.humidityPct = h.relative_humidity_2m?.[idx] != null ? Number(h.relative_humidity_2m[idx]) : -1;
        r.windKmh = h.wind_speed_10m?.[idx] != null ? Number(h.wind_speed_10m[idx]) : -1;
        r.precipMm = h.precipitation?.[idx] != null ? Number(h.precipitation[idx]) : -1;
        updated++;
      }
    }
    if (updated > 0) saveData();
    return updated;
  }

  function inferBaselineRhr(entries) {
    let sum = 0, n = 0;
    for (const w of entries) {
      if (w.restingHr >= 35 && w.restingHr <= 85) { sum += w.restingHr; n++; if (n >= 60) break; }
    }
    return n > 0 ? sum / n : 55;
  }

  function detectMaxHrFromRuns(runs) {
    const vals = [];
    for (const r of runs) {
      if (r.maxHr >= 145 && r.maxHr <= 215) vals.push(r.maxHr);
    }
    if (!vals.length) return 0;
    vals.sort((a, b) => b - a);
    return vals.length >= 10 ? vals[1] : vals[0];
  }

  function resolveEffectiveMaxHr(runs = state.runs) {
    if (state.prefs.profileMaxHr >= 140 && state.prefs.profileMaxHr <= 220) {
      return state.prefs.profileMaxHr;
    }
    const detected = detectMaxHrFromRuns(runs);
    if (detected >= 155) return detected;
    if (state.prefs.profileAge >= 12 && state.prefs.profileAge <= 95) {
      return Math.round(208 - 0.7 * state.prefs.profileAge);
    }
    return 188;
  }

  function inferMaxHr(runs) {
    return resolveEffectiveMaxHr(runs);
  }

  function estimateRunVo2Max(r, restingHr, maxHr) {
    if (!r || r.avgHr < 95 || r.movingTime < 720 || r.distance < 1500) return 0;
    const rhr = restingHr >= 35 && restingHr <= 85 ? restingHr : 55;
    const mhr = maxHr >= 155 && maxHr <= 215 ? maxHr : 188;
    if (mhr <= rhr + 40) return 0;
    const v = r.distance / (r.movingTime / 60);
    if (v < 90 || v > 420) return 0;
    const vo2AtSpeed = -4.60 + 0.182258 * v + 0.000104 * v * v;
    const pctHrr = (r.avgHr - rhr) / (mhr - rhr);
    if (pctHrr < 0.40 || pctHrr > 1.02) return 0;
    const est = vo2AtSpeed / Math.max(0.45, Math.min(0.98, pctHrr));
    return est >= 25 && est <= 82 ? est : 0;
  }

  function computeWellnessSummary(periodEntries, periodRuns = [], allRuns = state.runs, allWellness = state.wellness) {
    const s = { vo2: 0, avgVo2: 0, vo2Est: false, vo2Date: "", rhr: 0, avgRhr: 0, hrv: 0, avgHrv: 0, sleepScore: 0, avgSleepScore: 0, avgSleepHrs: 0, count: periodEntries.length };
    let vo2Sum = 0, vo2N = 0, rhrSum = 0, rhrN = 0, hrvSum = 0, hrvN = 0, slSum = 0, slN = 0, scSum = 0, scN = 0;
    for (const w of periodEntries) {
      if (w.vo2max > 15) { if (!s.vo2) { s.vo2 = w.vo2max; s.vo2Date = w.date; } vo2Sum += w.vo2max; vo2N++; }
      if (w.restingHr > 25) { if (!s.rhr) s.rhr = w.restingHr; rhrSum += w.restingHr; rhrN++; }
      if (w.hrv > 0) { if (!s.hrv) s.hrv = w.hrv; hrvSum += w.hrv; hrvN++; }
      if (w.sleepScore > 0) { if (!s.sleepScore) s.sleepScore = w.sleepScore; scSum += w.sleepScore; scN++; }
      if (w.sleepSecs > 3600) { slSum += w.sleepSecs / 3600; slN++; }
    }
    if (vo2N > 0) {
      s.avgVo2 = vo2Sum / vo2N;
    } else if (periodRuns.length > 0) {
      const rhr = inferBaselineRhr(allWellness);
      const mhr = inferMaxHr(allRuns);
      let eSum = 0, eN = 0;
      for (const r of periodRuns) {
        const est = estimateRunVo2Max(r, rhr, mhr);
        if (est > 0) {
          if (!s.vo2) { s.vo2 = est; s.vo2Date = r.date; }
          eSum += est; eN++;
        }
      }
      if (eN > 0) { s.avgVo2 = eSum / eN; s.vo2Est = true; }
    }
    if (rhrN) s.avgRhr = rhrSum / rhrN;
    if (hrvN) s.avgHrv = hrvSum / hrvN;
    if (slN) s.avgSleepHrs = slSum / slN;
    if (scN) s.avgSleepScore = scSum / scN;
    return s;
  }

  function buildMonthKeys(items, maxMonths) {
    const now = new Date();
    let startYear = now.getFullYear();
    let startMonth = now.getMonth(); // 0..11
    if (maxMonths > 0) {
      const d = new Date(now.getFullYear(), now.getMonth() - (maxMonths - 1), 1);
      startYear = d.getFullYear();
      startMonth = d.getMonth();
    } else if (items.length > 0) {
      let oldest = items[items.length - 1].date;
      for (const it of items) {
        if (it.date && it.date < oldest) oldest = it.date;
      }
      if (oldest && oldest.length >= 7) {
        startYear = parseInt(oldest.slice(0, 4), 10);
        startMonth = parseInt(oldest.slice(5, 7), 10) - 1;
      }
      const cap = new Date(now.getFullYear(), now.getMonth() - 71, 1);
      if (new Date(startYear, startMonth, 1) < cap) {
        startYear = cap.getFullYear();
        startMonth = cap.getMonth();
      }
    } else {
      const d = new Date(now.getFullYear(), now.getMonth() - 11, 1);
      startYear = d.getFullYear();
      startMonth = d.getMonth();
    }

    const keys = [];
    const cursor = new Date(startYear, startMonth, 1);
    const end = new Date(now.getFullYear(), now.getMonth(), 1);
    while (cursor <= end) {
      const ym = `${cursor.getFullYear()}-${String(cursor.getMonth() + 1).padStart(2, "0")}`;
      const label = cursor.toLocaleDateString("en-US", { month: "short", year: "2-digit" });
      keys.push({ ym, label });
      cursor.setMonth(cursor.getMonth() + 1);
    }
    return keys;
  }

  function computeMonthlyRuns(runs, maxMonths) {
    const keys = buildMonthKeys(runs, maxMonths);
    const map = new Map(keys.map((k) => [k.ym, { ...k, dist: 0, moving: 0, hrSum: 0, hrSec: 0, effSum: 0, effSec: 0, count: 0 }]));
    for (const r of runs) {
      const mp = map.get(r.date.slice(0, 7));
      if (!mp) continue;
      mp.count++;
      mp.dist += r.distance;
      mp.moving += r.movingTime;
      if (r.avgHr > 40 && r.movingTime > 0) { mp.hrSum += r.avgHr * r.movingTime; mp.hrSec += r.movingTime; }
      const eff = runEfficiency(r);
      if (eff > 0 && r.movingTime > 0) { mp.effSum += eff * r.movingTime; mp.effSec += r.movingTime; }
    }
    return Array.from(map.values());
  }

  function computeMonthlyWellness(entries, runs, maxMonths) {
    const combined = entries.length ? entries : runs;
    const keys = buildMonthKeys(combined, maxMonths);
    const map = new Map(keys.map((k) => [k.ym, { ...k, vo2Sum: 0, vo2N: 0, rhrSum: 0, rhrN: 0 }]));
    let hasGarminVo2 = false;
    for (const w of entries) {
      const mp = map.get(w.date.slice(0, 7));
      if (!mp) continue;
      if (w.vo2max > 15) { mp.vo2Sum += w.vo2max; mp.vo2N++; hasGarminVo2 = true; }
      if (w.restingHr > 25) { mp.rhrSum += w.restingHr; mp.rhrN++; }
    }
    if (!hasGarminVo2 && runs.length) {
      const rhr = inferBaselineRhr(entries);
      const mhr = inferMaxHr(runs);
      for (const r of runs) {
        const mp = map.get(r.date.slice(0, 7));
        if (!mp) continue;
        const est = estimateRunVo2Max(r, rhr, mhr);
        if (est > 15) { mp.vo2Sum += est; mp.vo2N++; }
      }
    }
    return { points: Array.from(map.values()), isEstimatedVo2: !hasGarminVo2 };
  }

  // ---------- Intervals.icu API (CORS-enabled /api/v1/) ----------
  async function intervalsGet(path, apiKey) {
    const auth = "Basic " + btoa("API_KEY:" + apiKey.trim());
    const resp = await fetch(`https://intervals.icu/api/v1/athlete/0${path}`, {
      headers: { Authorization: auth, Accept: "application/json" }
    });
    if (resp.status === 401 || resp.status === 403) {
      throw new Error("Invalid Intervals.icu API key. Check Settings → Developer Settings on intervals.icu.");
    }
    if (!resp.ok) {
      throw new Error(`Intervals.icu HTTP ${resp.status}`);
    }
    return resp.json();
  }

  function isRunType(t) {
    const n = (t || "").toLowerCase();
    return n.includes("run") || n.includes("treadmill");
  }

  async function syncIntervals(fullHistory, onProgress) {
    const key = state.prefs.intervalsKey.trim();
    if (!key) {
      toast("Paste your free Intervals.icu API key in You → Settings first.");
      switchTab("settings");
      return;
    }
    if (state.isSyncing) return;
    state.isSyncing = true;
    setSyncButtonsBusy(true);

    try {
      onProgress?.("Connecting to Intervals.icu...");
      const profile = await intervalsGet("", key);
      const name = (profile.name || `${profile.firstname || ""} ${profile.lastname || ""}`).trim();
      if (name) state.prefs.athleteName = name;
      if (!state.prefs.weatherCity && profile.city) {
        state.prefs.weatherCity = profile.country ? `${profile.city}, ${profile.country}` : profile.city;
      }

      const today = todayYmd();
      const endYear = new Date().getFullYear();

      const runMap = new Map(state.runs.filter((r) => !r.isSample).map((r) => [String(r.id), r]));
      const wellMap = new Map(state.wellness.filter((w) => !w.isSample).map((w) => [w.date, w]));

      let runsAdded = 0;
      let wellAdded = 0;

      const newestRealRun = state.runs.find((r) => !r.isSample);
      if (!fullHistory && newestRealRun) {
        const d = new Date(newestRealRun.date + "T12:00:00");
        d.setDate(d.getDate() - 3);
        const oldest = d.toISOString().slice(0, 10);
        onProgress?.(`Syncing runs since ${oldest}...`);
        const acts = await intervalsGet(`/activities?oldest=${oldest}&newest=${today}`, key);
        for (const item of acts) {
          const parsed = parseIntervalsActivity(item);
          if (parsed) {
            const prev = runMap.get(String(parsed.id));
            if (prev && hasWeather(prev) && !hasWeather(parsed)) {
              parsed.tempC = prev.tempC; parsed.feelsLikeC = prev.feelsLikeC;
              parsed.windKmh = prev.windKmh; parsed.humidityPct = prev.humidityPct; parsed.precipMm = prev.precipMm;
            }
            runMap.set(String(parsed.id), parsed);
            runsAdded++;
          }
        }
        onProgress?.("Syncing Garmin wellness...");
        try {
          const well = await intervalsGet(`/wellness?oldest=${daysAgoYmd(30)}&newest=${today}`, key);
          for (const w of well) {
            const pw = parseIntervalsWellness(w);
            if (pw) { wellMap.set(pw.date, pw); wellAdded++; }
          }
        } catch (ignored) {}
      } else {
        for (let yr = endYear; yr >= 2012; yr -= 2) {
          const chunkStart = Math.max(2012, yr - 1);
          const oldest = `${chunkStart}-01-01`;
          const newest = yr === endYear ? today : `${yr}-12-31`;
          onProgress?.(`Syncing runs ${chunkStart}–${yr} (${runsAdded} found)...`);
          const acts = await intervalsGet(`/activities?oldest=${oldest}&newest=${newest}`, key);
          for (const item of acts) {
            const parsed = parseIntervalsActivity(item);
            if (parsed) { runMap.set(String(parsed.id), parsed); runsAdded++; }
          }
        }
        for (let yr = endYear; yr >= 2016; yr -= 2) {
          const chunkStart = Math.max(2016, yr - 1);
          const oldest = `${chunkStart}-01-01`;
          const newest = yr === endYear ? today : `${yr}-12-31`;
          onProgress?.(`Syncing Garmin health ${chunkStart}–${yr}...`);
          try {
            const well = await intervalsGet(`/wellness?oldest=${oldest}&newest=${newest}`, key);
            for (const w of well) {
              const pw = parseIntervalsWellness(w);
              if (pw) { wellMap.set(pw.date, pw); wellAdded++; }
            }
          } catch (ignored) {}
        }
      }

      if (runMap.size > 0) state.runs = Array.from(runMap.values());
      if (wellMap.size > 0) state.wellness = Array.from(wellMap.values());
      state.prefs.lastSyncMs = Date.now();
      savePrefs();
      saveData();

      let weatherMatched = 0;
      if (state.prefs.weatherCity || state.prefs.weatherLat != null) {
        try {
          weatherMatched = await enrichWeatherForRuns(null, onProgress);
        } catch (ignored) {}
      }

      const msg = `Synced ${runsAdded} runs${wellAdded > 0 ? `, ${wellAdded} health days` : ""}${weatherMatched > 0 ? `, ${weatherMatched} weather matched` : ""}!`;
      onProgress?.(msg);
      toast(msg);
      renderAll();
    } catch (err) {
      const msg = `Sync failed: ${err.message}`;
      onProgress?.(msg);
      toast(msg);
    } finally {
      state.isSyncing = false;
      setSyncButtonsBusy(false);
    }
  }

  function parseIntervalsActivity(item) {
    const distance = Number(item.distance) || 0;
    const movingTime = Number(item.moving_time) || 0;
    if (distance <= 10 && movingTime <= 10) return null;
    const type = item.type || "";
    if (!isRunType(type)) return null;

    const dateLocal = item.start_date_local || item.start_date || "";
    const date = dateLocal.slice(0, 10);
    if (date.length !== 10) return null;
    const parsedHour = dateLocal.length >= 13 ? parseInt(dateLocal.slice(11, 13), 10) : 7;
    const startHour = isFinite(parsedHour) && parsedHour >= 0 && parsedHour <= 23 ? parsedHour : 7;
    const epoch = item.start_date
      ? Math.floor(new Date(item.start_date).getTime() / 1000)
      : Math.floor(new Date(date + "T07:00:00").getTime() / 1000);

    const rawTemp = item.average_weather_temp ?? item.average_temp;
    const tempC = rawTemp != null && isFinite(Number(rawTemp)) && Number(rawTemp) > -60 && Number(rawTemp) < 65 ? Number(rawTemp) : -999;
    const rawFeels = item.average_feels_like ?? item.feels_like;
    const feelsLikeC = rawFeels != null && isFinite(Number(rawFeels)) ? Number(rawFeels) : tempC;
    const windKmh = item.average_wind_speed != null && isFinite(Number(item.average_wind_speed)) ? Number(item.average_wind_speed) * 3.6 : -1;

    return {
      id: String(item.id || `${date}_${Math.round(distance)}`),
      name: (item.name || type).trim(),
      sportType: type,
      date,
      startHour,
      startEpoch: epoch,
      distance,
      movingTime,
      elapsedTime: Number(item.elapsed_time) || movingTime,
      elevation: Number(item.total_elevation_gain) || 0,
      avgHr: Number(item.average_heartrate) || 0,
      maxHr: Number(item.max_heartrate) || 0,
      avgCadence: Number(item.average_cadence) || 0,
      load: Number(item.icu_training_load) || 0,
      tempC,
      feelsLikeC,
      windKmh,
      humidityPct: -1,
      precipMm: -1,
      isSample: false
    };
  }

  function firstPositive(obj, keys) {
    for (const k of keys) {
      const v = Number(obj[k]);
      if (isFinite(v) && v > 0) return v;
    }
    return 0;
  }

  function parseIntervalsWellness(item) {
    const date = (item.id || "").slice(0, 10);
    if (date.length !== 10) return null;
    const w = {
      date,
      vo2max: firstPositive(item, ["vo2max", "vo2Max", "VO2Max", "vo2_max", "GarminVO2Max", "VO2MaxGarmin"]),
      restingHr: firstPositive(item, ["restingHR", "resting_hr", "restingHr"]),
      hrv: firstPositive(item, ["hrv", "hrvRMSSD", "hrvSDNN"]),
      sleepSecs: Number(item.sleepSecs) || 0,
      sleepScore: firstPositive(item, ["sleepScore", "sleep_score"]),
      weight: Number(item.weight) || 0,
      isSample: false
    };
    return (w.vo2max || w.restingHr || w.hrv || w.sleepSecs || w.sleepScore || w.weight) ? w : null;
  }

  function setSyncButtonsBusy(busy) {
    ["btnTopSync", "btnDashSync", "btnSaveFullSync", "btnSyncNew"].forEach((id) => {
      const b = $(id);
      if (b) b.disabled = busy;
    });
  }

  // ---------- Garmin CSV Import ----------
  function parseCsvLine(line) {
    const out = [];
    let cur = "";
    let inQ = false;
    for (let i = 0; i < line.length; i++) {
      const c = line[i];
      if (c === '"') {
        if (inQ && line[i + 1] === '"') { cur += '"'; i++; }
        else inQ = !inQ;
      } else if (c === "," && !inQ) {
        out.push(cur);
        cur = "";
      } else {
        cur += c;
      }
    }
    out.push(cur);
    return out;
  }

  function parseDurationToSec(raw) {
    if (!raw || raw === "--") return 0;
    const clean = raw.trim().split(".")[0];
    const parts = clean.split(":").map((x) => parseInt(x, 10));
    if (parts.some(isNaN)) return 0;
    if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
    if (parts.length === 2) return parts[0] * 60 + parts[1];
    return 0;
  }

  async function importGarminCsv(file, csvInMiles) {
    const text = (await file.text()).replace(/^\uFEFF/, "");
    const lines = text.split(/\r?\n/).filter((l) => l.trim());
    if (lines.length < 2) return 0;

    const headers = parseCsvLine(lines[0]).map((h) => h.trim().toLowerCase());
    const idxOf = (...names) => {
      for (const n of names) {
        const idx = headers.indexOf(n);
        if (idx !== -1) return idx;
      }
      return -1;
    };

    const iType = idxOf("activity type", "type");
    const iDate = idxOf("date", "start time");
    const iTitle = idxOf("title", "name");
    const iDist = idxOf("distance");
    const iMov = idxOf("moving time", "time");
    const iElap = idxOf("elapsed time", "time");
    const iHr = idxOf("avg hr", "average heart rate");
    const iMaxHr = idxOf("max hr", "max heart rate");
    const iElev = idxOf("total ascent", "elevation gain", "elev gain");
    const iCad = idxOf("avg run cadence", "avg cadence");

    const num = (v) => {
      if (!v || v === "--") return 0;
      const n = parseFloat(v.replace(/,/g, "").replace(/[^0-9.-]/g, ""));
      return isFinite(n) ? n : 0;
    };

    const runMap = new Map(state.runs.filter((r) => !r.isSample).map((r) => [String(r.id), r]));
    let added = 0;

    for (let i = 1; i < lines.length; i++) {
      const f = parseCsvLine(lines[i]);
      const type = iType >= 0 ? (f[iType] || "").trim() : "Run";
      if (!isRunType(type)) continue;

      const rawDist = iDist >= 0 ? num(f[iDist]) : 0;
      if (rawDist <= 0) continue;

      const dateRaw = iDate >= 0 ? (f[iDate] || "").trim() : "";
      const date = dateRaw.slice(0, 10);
      if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) continue;

      const distMeters = rawDist * (csvInMiles ? METERS_PER_MILE : METERS_PER_KM);
      let moving = iMov >= 0 ? parseDurationToSec(f[iMov]) : 0;
      let elapsed = iElap >= 0 ? parseDurationToSec(f[iElap]) : moving;
      if (!moving) moving = elapsed;
      if (!elapsed) elapsed = moving;

      const elevRaw = iElev >= 0 ? num(f[iElev]) : 0;
      const elevM = csvInMiles ? elevRaw / 3.28084 : elevRaw;
      const title = (iTitle >= 0 ? (f[iTitle] || "").trim() : "") || type;
      const id = `csv_${date}_${Math.round(distMeters)}_${title.slice(0, 16)}`;

      runMap.set(id, {
        id,
        name: title,
        sportType: type,
        date,
        startEpoch: Math.floor(new Date(dateRaw.replace(" ", "T")).getTime() / 1000) || Math.floor(new Date(date + "T07:00:00").getTime() / 1000),
        distance: distMeters,
        movingTime: moving,
        elapsedTime: elapsed,
        elevation: elevM,
        avgHr: iHr >= 0 ? num(f[iHr]) : 0,
        maxHr: iMaxHr >= 0 ? num(f[iMaxHr]) : 0,
        avgCadence: iCad >= 0 ? num(f[iCad]) : 0,
        load: 0,
        isSample: false
      });
      added++;
    }

    if (added > 0) {
      state.runs = Array.from(runMap.values());
      state.prefs.lastSyncMs = Date.now();
      savePrefs();
      saveData();
      renderAll();
    }
    return added;
  }

  // ---------- Sample Data ----------
  function seedSampleData() {
    const runs = [];
    const wellness = [];
    let seed = 42;
    const rand = () => { seed = (seed * 1664525 + 1013904223) % 4294967296; return seed / 4294967296; };

    const easyNames = ["Morning Easy Run", "Swansea Bay Loop", "Recovery Jog", "Park Shakeout", "Aerobic Base Run"];
    const tempoNames = ["Threshold Tempo", "Cruise Intervals", "Progression Run", "Fast Finish 10K"];
    const longNames = ["Sunday Long Run", "Coastal Path Long Run", "Endurance Builder", "Half Marathon Prep"];

    const today = new Date();
    const start = new Date(today.getFullYear() - 3, today.getMonth(), today.getDate() + 7);
    const totalDays = Math.max(1, Math.round((today - start) / 86400000));
    let idCounter = -1;

    for (let d = new Date(start), idx = 0; d <= today; d.setDate(d.getDate() + 1), idx++) {
      const ymd = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
      const p = idx / totalDays;

      wellness.push({
        date: ymd,
        vo2max: +(48.0 + 5.2 * p + (rand() - 0.5) * 0.8).toFixed(1),
        restingHr: Math.round(55 - 6 * p + (rand() - 0.5) * 3),
        hrv: Math.round(52 + 14 * p + (rand() - 0.5) * 10),
        sleepSecs: Math.round((7.3 + (rand() - 0.5) * 1.2) * 3600),
        sleepScore: Math.round(78 + (rand() - 0.5) * 18),
        weight: +(76 - 2 * p).toFixed(1),
        isSample: true
      });

      const dow = d.getDay(); // 0=Sun..6=Sat
      let shouldRun = false;
      let kind = "easy";
      if (dow === 2 || dow === 4 || dow === 6) {
        shouldRun = rand() < 0.78;
        kind = dow === 4 && rand() < 0.55 ? "tempo" : "easy";
      } else if (dow === 0) {
        shouldRun = rand() < 0.82;
        kind = "long";
      } else if (dow === 3) {
        shouldRun = rand() < 0.35;
      }

      if (shouldRun) {
        const basePace = 355 - 28 * p;
        const baseHr = 148 - 10 * p;
        let distKm, pace, hr, elev, name, sportType = "Run";
        if (kind === "long") {
          distKm = 13 + rand() * 9.5 + 2.5 * p;
          pace = basePace + 8 + (rand() - 0.5) * 14;
          hr = baseHr + 4 + (rand() - 0.5) * 8;
          elev = distKm * (7 + rand() * 8);
          name = longNames[Math.floor(rand() * longNames.length)];
          if (rand() < 0.3) { sportType = "TrailRun"; elev *= 1.7; pace += 20; }
        } else if (kind === "tempo") {
          distKm = 5.1 + rand() * 6;
          pace = basePace - 38 + (rand() - 0.5) * 12;
          hr = baseHr + 18 + (rand() - 0.5) * 7;
          elev = distKm * (4 + rand() * 5);
          name = tempoNames[Math.floor(rand() * tempoNames.length)];
        } else {
          distKm = 5.2 + rand() * 5.2;
          pace = basePace + (rand() - 0.5) * 18;
          hr = baseHr + (rand() - 0.5) * 9;
          elev = distKm * (4.5 + rand() * 5.5);
          name = easyNames[Math.floor(rand() * easyNames.length)];
        }
        const moving = Math.round(distKm * pace);
        runs.push({
          id: String(idCounter--),
          name,
          sportType,
          date: ymd,
          startEpoch: Math.floor(new Date(ymd + "T07:15:00").getTime() / 1000),
          distance: distKm * 1000,
          movingTime: moving,
          elapsedTime: moving + Math.floor(rand() * 90),
          elevation: elev,
          avgHr: hr,
          maxHr: Math.min(196, hr + 12 + rand() * 10),
          avgCadence: 84 + rand() * 6,
          load: Math.max(15, (moving / 60) * ((hr - 105) / 35)),
          isSample: true
        });
      }
    }

    state.runs = runs;
    state.wellness = wellness;
    saveData();
    renderAll();
    toast(`Loaded ${runs.length} sample runs & 3 years of health data!`);
  }

  // ---------- Gemini AI Coach ----------
  function buildCoachContext() {
    const u = unitLabel();
    const lines = [
      "You are an experienced, supportive, evidence-based running coach analyzing the user's real Garmin running history & health metrics.",
      `Give concise, practical, personalized advice grounded directly in their numbers and profile below. Use ${u} and min/${u}.`,
      "Do not diagnose medical conditions; suggest seeing a professional if they mention sharp or persistent pain.",
      ""
    ];

    const profParts = [];
    if (state.prefs.profileAge > 0) profParts.push(`Age: ${state.prefs.profileAge}`);
    if (state.prefs.profileSex) profParts.push(`Sex: ${state.prefs.profileSex}`);
    const detectedMax = detectMaxHrFromRuns(state.runs);
    const effMax = resolveEffectiveMaxHr(state.runs);
    const maxSrc = state.prefs.profileMaxHr >= 140 ? "manual"
      : (detectedMax >= 155 ? "auto-detected from Garmin runs" : "estimated");
    profParts.push(`Max HR: ${Math.round(effMax)} bpm (${maxSrc})`);

    lines.push("=== ATHLETE PROFILE & GOALS ===");
    lines.push(profParts.join(" | "));
    if (state.prefs.profileGoal) lines.push(`Goal: ${state.prefs.profileGoal}`);
    if (state.prefs.profileDays) lines.push(`Weekly availability: ${state.prefs.profileDays}`);
    if (state.prefs.profileNotes) lines.push(`Injuries / Notes: ${state.prefs.profileNotes}`);
    lines.push("");

    if (!state.runs.length) {
      lines.push("ATHLETE DATA: No runs synced yet.");
      return lines.join("\n");
    }

    const all = computeSummary(state.runs);
    const ins = computeInsights(state.runs);
    lines.push("=== ALL-TIME SUMMARY ===");
    lines.push(`Total Runs: ${all.count} | Distance: ${fmtDistance(all.dist)} | Avg Pace: ${fmtPace(all.avgPaceSec)} | Avg HR: ${fmtHr(all.avgHr)} | Elev: ${fmtElevation(all.elev)}`);

    const prs = computePersonalBests(state.runs);
    if (prs.length) {
      lines.push("\n=== ESTIMATED PERSONAL BESTS ===");
      for (const pr of prs) {
        const paceU = state.prefs.useMiles ? pr.paceSecPerKm * 1.609344 : pr.paceSecPerKm;
        lines.push(`${pr.label}: ${fmtDuration(pr.estSec)} (${fmtPace(paceU)}) on ${pr.run.date}`);
      }
    }

    lines.push("\n=== TRAINING LOAD & HR-VS-PACE EFFICIENCY ===");
    lines.push(`Last 7d: ${fmtDistance(ins.last7)} | 28d Weekly Avg: ${fmtDistance(ins.wkAvg28)} | ACWR: ${ins.acwr.toFixed(2)}`);
    lines.push(`Weekly Streak: ${ins.currentStreak} weeks current (${ins.longestStreak} longest)`);
    if (ins.recEff > 0) {
      lines.push(`Aerobic Efficiency (90d): ${ins.recEff.toFixed(2)} m/beat (${ins.effDeltaPct >= 0 ? "+" : ""}${ins.effDeltaPct.toFixed(1)}% vs prior 90d)`);
    }

    const zones = computeHrZoneComparison(state.runs);
    if (zones.length) {
      lines.push("\n=== PACE BY HEART RATE ZONE (RECENT 90D VS PRIOR) ===");
      const f = state.prefs.useMiles ? 1.609344 : 1;
      for (const z of zones) {
        lines.push(`${z.label}: Recent 90d ${z.recentN ? fmtPace(z.recentPaceKm * f) : "N/A"} (${z.recentN}) vs Prior ${z.olderN ? fmtPace(z.olderPaceKm * f) : "N/A"} (${z.olderN})`);
      }
    }

    const ws = computeWellnessSummary(state.wellness, state.runs, state.runs, state.wellness);
    if (ws.count > 0 || ws.avgVo2 > 0) {
      lines.push("\n=== GARMIN WELLNESS ===");
      if (ws.avgVo2) lines.push(`VO2 Max: ${ws.avgVo2.toFixed(1)}${ws.vo2Est ? " (est. from pace/HR)" : ""}`);
      if (ws.rhr) lines.push(`Resting HR: ${Math.round(ws.rhr)} bpm (avg: ${Math.round(ws.avgRhr || ws.rhr)} bpm)`);
      if (ws.hrv) lines.push(`HRV: ${Math.round(ws.hrv)} ms (avg: ${Math.round(ws.avgHrv || ws.hrv)} ms)`);
      if (ws.avgSleepScore || ws.avgSleepHrs) lines.push(`Sleep: avg score ${Math.round(ws.avgSleepScore)}, avg ${ws.avgSleepHrs.toFixed(1)}h`);
    }

    if (state.wellness.length) {
      lines.push("\n=== RECENT 14 DAYS DAILY GARMIN RECOVERY ===");
      for (const w of state.wellness.slice(0, 14)) {
        const b = [];
        if (w.sleepSecs > 3600) {
          const h = Math.floor(w.sleepSecs / 3600);
          const m = Math.floor((w.sleepSecs % 3600) / 60);
          b.push(`Sleep ${h}h${String(m).padStart(2, "0")}m${w.sleepScore > 0 ? ` (score ${Math.round(w.sleepScore)})` : ""}`);
        } else if (w.sleepScore > 0) b.push(`Sleep score ${Math.round(w.sleepScore)}`);
        if (w.hrv > 0) b.push(`HRV ${Math.round(w.hrv)} ms`);
        if (w.restingHr > 25) b.push(`RHR ${Math.round(w.restingHr)}`);
        if (w.vo2max > 15) b.push(`VO2 ${w.vo2max.toFixed(1)}`);
        if (w.weight > 20) b.push(`Wt ${w.weight.toFixed(1)}kg`);
        if (b.length) lines.push(`${w.date}: ${b.join(" | ")}`);
      }
    }

    lines.push("\n=== LAST 12 WEEKS WEEKLY TRAINING LOG ===");
    const nowD = new Date();
    const dayIdx = (nowD.getDay() + 6) % 7;
    const thisMon = new Date(nowD.getFullYear(), nowD.getMonth(), nowD.getDate() - dayIdx);
    for (let w = 0; w < 12; w++) {
      const wsDate = new Date(thisMon.getFullYear(), thisMon.getMonth(), thisMon.getDate() - w * 7);
      const weDate = new Date(wsDate.getFullYear(), wsDate.getMonth(), wsDate.getDate() + 6);
      const wsYmd = `${wsDate.getFullYear()}-${String(wsDate.getMonth() + 1).padStart(2, "0")}-${String(wsDate.getDate()).padStart(2, "0")}`;
      const weYmd = `${weDate.getFullYear()}-${String(weDate.getMonth() + 1).padStart(2, "0")}-${String(weDate.getDate()).padStart(2, "0")}`;
      const wkRuns = state.runs.filter((r) => r.date >= wsYmd && r.date <= weYmd);
      if (!wkRuns.length) {
        lines.push(`${wsYmd}: 0 runs (Rest week)`);
      } else {
        const s = computeSummary(wkRuns);
        const ld = wkRuns.reduce((a, r) => a + (r.load || 0), 0);
        lines.push(`${wsYmd}: ${s.count} runs | ${fmtDistance(s.dist)} | Time ${fmtDuration(s.time)} | Avg ${fmtPace(s.avgPaceSec)} | HR ${fmtHr(s.avgHr)} | Elev +${fmtElevation(s.elev)}${ld > 0 ? ` | Load ${Math.round(ld)}` : ""}`);
      }
    }

    lines.push("\n=== YEARLY BREAKDOWN ===");
    const byYear = new Map();
    for (const r of state.runs) {
      const y = r.date.slice(0, 4);
      if (!byYear.has(y)) byYear.set(y, []);
      byYear.get(y).push(r);
    }
    for (const y of Array.from(byYear.keys()).sort()) {
      const ys = computeSummary(byYear.get(y));
      lines.push(`${y}: ${ys.count} runs, ${fmtDistance(ys.dist)}, avg pace ${fmtPace(ys.avgPaceSec)}, avg HR ${fmtHr(ys.avgHr)}`);
    }

    const wa = computeWeatherAnalysis(state.runs);
    if (wa.count > 0) {
      const f = state.prefs.useMiles ? 1.609344 : 1;
      lines.push(`\n=== WEATHER IMPACT ON PACE & HEART RATE (${wa.count} runs) ===`);
      for (const b of wa.tempBands) {
        if (b.count > 0) lines.push(`${b.label}: ${b.count} runs, avg ${fmtPace(b.avgPaceKm * f)}, HR ${fmtHr(b.avgHr)}, eff ${b.avgEff.toFixed(2)} m/beat`);
      }
      if (wa.windy.count > 0 && wa.calm.count > 0) {
        lines.push(`Wind: ${wa.windy.label} (${fmtPace(wa.windy.avgPaceKm * f)}, HR ${fmtHr(wa.windy.avgHr)}) vs ${wa.calm.label} (${fmtPace(wa.calm.avgPaceKm * f)}, HR ${fmtHr(wa.calm.avgHr)})`);
      }
      if (wa.wet.count > 0 && wa.dry.count > 0) {
        lines.push(`Rain: Wet ${wa.wet.count} runs (${fmtPace(wa.wet.avgPaceKm * f)}, HR ${fmtHr(wa.wet.avgHr)}) vs Dry ${wa.dry.count} runs (${fmtPace(wa.dry.avgPaceKm * f)}, HR ${fmtHr(wa.dry.avgHr)})`);
      }
    }

    lines.push("\n=== MOST RECENT 35 RUNS (FULL DETAILS) ===");
    for (const r of state.runs.slice(0, 35)) {
      lines.push(formatDetailedRunLine(r));
    }
    return lines.join("\n");
  }

  function formatDetailedRunLine(r) {
    const spm = r.avgCadence > 0 ? (r.avgCadence < 120 ? r.avgCadence * 2 : r.avgCadence) : 0;
    const parts = [
      r.date,
      r.name,
      fmtDistance(r.distance),
      fmtDuration(r.movingTime) + (r.elapsedTime > r.movingTime + 30 ? ` (elapsed ${fmtDuration(r.elapsedTime)})` : ""),
      fmtPace(runPaceSec(r))
    ];
    if (r.avgHr > 40) parts.push(`HR ${Math.round(r.avgHr)}${r.maxHr > 40 ? ` (max ${Math.round(r.maxHr)})` : ""}`);
    if (spm > 0) parts.push(`${Math.round(spm)} spm`);
    if (r.elevation >= 1) parts.push(`Elev +${fmtElevation(r.elevation)}`);
    if (r.load > 0) parts.push(`Load ${Math.round(r.load)}`);
    const eff = runEfficiency(r);
    if (eff > 0) parts.push(`Eff ${eff.toFixed(2)}`);
    if (hasWeather(r)) {
      let wx = `Wx: ${fmtTemp(r.tempC)}`;
      if (r.windKmh >= 0) wx += `, ${fmtWind(r.windKmh)}`;
      if (r.humidityPct >= 0) wx += `, ${Math.round(r.humidityPct)}% RH`;
      if (r.precipMm >= 0.3) wx += `, ${r.precipMm.toFixed(1)}mm rain`;
      parts.push(wx);
    }
    return parts.join(" | ");
  }

  async function fetchActivityDeepSummaryWeb(run) {
    const key = (state.prefs.intervalsKey || "").trim();
    if (!key || !run || String(run.id).startsWith("csv_")) return "";
    const headers = { Authorization: `Basic ${btoa("API_KEY:" + key)}`, Accept: "application/json" };
    const splitLenM = state.prefs.useMiles ? METERS_PER_MILE : METERS_PER_KM;
    const u = unitLabel();
    try {
      const actResp = await fetch(`https://intervals.icu/api/v1/activity/${encodeURIComponent(run.id)}?intervals=true`, { headers });
      if (!actResp.ok) return "";
      const act = await actResp.json();
      const lines = [];
      const meta = [];
      if (typeof act.decoupling === "number" && isFinite(act.decoupling)) meta.push(`Aerobic Decoupling: ${act.decoupling.toFixed(1)}%`);
      if (act.gap > 0.5 && act.gap < 10) meta.push(`GAP: ${fmtPace(splitLenM / act.gap)}`);
      if (act.average_stride > 0.3 && act.average_stride < 3) meta.push(`Avg Stride: ${act.average_stride.toFixed(2)} m`);
      if (act.icu_intensity > 0) meta.push(`Intensity: ${Math.round(act.icu_intensity)}%`);
      if (act.trimp > 0) meta.push(`TRIMP: ${Math.round(act.trimp)}`);
      if (act.calories > 0) meta.push(`Calories: ${Math.round(act.calories)} kcal`);
      if (act.icu_ctl > 0 || act.icu_atl > 0) meta.push(`Fitness(CTL) ${Math.round(act.icu_ctl || 0)} / Fatigue(ATL) ${Math.round(act.icu_atl || 0)} / Form ${Math.round((act.icu_ctl || 0) - (act.icu_atl || 0))}`);
      if (meta.length) lines.push(`Advanced Metrics: ${meta.join(" | ")}`);
      if (act.description) lines.push(`Run Notes: ${String(act.description).replace(/\s+/g, " ").trim()}`);

      if (Array.isArray(act.icu_hr_zone_times)) {
        const tot = act.icu_hr_zone_times.reduce((a, v) => a + Math.max(0, Number(v) || 0), 0);
        if (tot > 30) {
          const z = [];
          act.icu_hr_zone_times.forEach((sec, idx) => {
            if (sec >= 15) z.push(`Z${idx + 1} ${fmtDuration(sec)} (${Math.round((sec * 100) / tot)}%)`);
          });
          if (z.length) lines.push(`HR Zones: ${z.join(" | ")}`);
        }
      }

      if (Array.isArray(act.icu_intervals) && act.icu_intervals.length > 1) {
        lines.push(`Detected Laps / Intervals (${act.icu_intervals.length}):`);
        for (const iv of act.icu_intervals.slice(0, 20)) {
          const dm = Number(iv.distance) || 0;
          const ds = Number(iv.moving_time || iv.elapsed_time) || 0;
          if (dm <= 20 && ds <= 10) continue;
          const p = dm > 20 ? fmtPace(ds / (dm / splitLenM)) : "--:--";
          const hr = iv.average_heartrate > 40 ? `, HR ${Math.round(iv.average_heartrate)} (max ${Math.round(iv.max_heartrate || 0)})` : "";
          let cad = Number(iv.average_cadence) || 0;
          if (cad > 0 && cad < 120) cad *= 2;
          const tag = iv.label ? `${iv.label} [${iv.type || "LAP"}]` : (iv.type || "LAP");
          lines.push(`  - ${tag}: ${fmtDistance(dm)} in ${fmtDuration(ds)} (${p})${hr}${cad > 100 ? `, ${Math.round(cad)} spm` : ""}`);
        }
      }

      try {
        const stResp = await fetch(`https://intervals.icu/api/v1/activity/${encodeURIComponent(run.id)}/streams.json?types=time,distance,heartrate,altitude,cadence`, { headers });
        if (stResp.ok) {
          const stRaw = await stResp.json();
          const map = {};
          if (Array.isArray(stRaw)) stRaw.forEach((s) => { if (s?.type && Array.isArray(s.data)) map[s.type] = s.data; });
          else if (stRaw && typeof stRaw === "object") Object.assign(map, stRaw);
          const time = map.time, dist = map.distance, hr = map.heartrate, alt = map.altitude || map.fixed_altitude, cad = map.cadence;
          if (Array.isArray(time) && Array.isArray(dist) && time.length >= 10 && dist.length === time.length) {
            lines.push(`Per-${u.toUpperCase()} Splits:`);
            let sNum = 1, sIdx = 0, target = splitLenM;
            for (let i = 1; i < dist.length; i++) {
              const reached = dist[i] >= target;
              const isEnd = i === dist.length - 1;
              if (!reached && !isEnd) continue;
              const segD = dist[i] - dist[sIdx], segT = time[i] - time[sIdx];
              if (segD >= 120 && segT >= 15) {
                const pSec = segT / (segD / splitLenM);
                let hrSum = 0, hrN = 0, hrMax = 0, cSum = 0, cN = 0, gain = 0, loss = 0;
                for (let k = sIdx; k <= i; k++) {
                  if (hr && hr[k] > 40) { hrSum += hr[k]; hrN++; if (hr[k] > hrMax) hrMax = hr[k]; }
                  if (cad && cad[k] > 30) { cSum += cad[k] < 120 ? cad[k] * 2 : cad[k]; cN++; }
                  if (alt && k > sIdx && alt[k] != null && alt[k - 1] != null) {
                    const df = alt[k] - alt[k - 1];
                    if (df > 0.4) gain += df; else if (df < -0.4) loss += -df;
                  }
                }
                const full = segD >= splitLenM * 0.9;
                const lbl = full ? `${u.toUpperCase()} ${sNum}` : `Final ${(segD / splitLenM).toFixed(2)} ${u}`;
                let row = `  ${lbl}: ${fmtPace(pSec)}`;
                if (hrN) row += ` | HR ${Math.round(hrSum / hrN)} (max ${Math.round(hrMax)})`;
                if (cN) row += ` | ${Math.round(cSum / cN)} spm`;
                if (alt && (gain >= 2 || loss >= 2)) row += ` | Elev +${Math.round(gain)}m/-${Math.round(loss)}m`;
                lines.push(row);
                sNum++; sIdx = i; target += splitLenM;
                if (sNum > 45) break;
              }
            }
            const mid = dist.findIndex((d) => d >= dist[dist.length - 1] / 2);
            if (mid > 5 && mid < dist.length - 5) {
              const p1 = (time[mid] - time[0]) / ((dist[mid] - dist[0]) / splitLenM);
              const p2 = (time[time.length - 1] - time[mid]) / ((dist[dist.length - 1] - dist[mid]) / splitLenM);
              const avgSlice = (arr, a, b) => {
                if (!arr) return 0;
                let s = 0, n = 0;
                for (let k = a; k <= b; k++) if (arr[k] > 40) { s += arr[k]; n++; }
                return n ? s / n : 0;
              };
              const hr1 = avgSlice(hr, 0, mid), hr2 = avgSlice(hr, mid, dist.length - 1);
              const drift = hr1 > 40 && hr2 > 40 ? `, HR drift ${hr2 - hr1 >= 0 ? "+" : ""}${Math.round(hr2 - hr1)} bpm (${(((hr2 - hr1) / hr1) * 100).toFixed(1)}%)` : "";
              lines.push(`Half-by-Half: 1st Half ${fmtPace(p1)}${hr1 > 40 ? ` @ ${Math.round(hr1)} bpm` : ""} vs 2nd Half ${fmtPace(p2)}${hr2 > 40 ? ` @ ${Math.round(hr2)} bpm` : ""}${drift}`);
            }
          }
        }
      } catch {}
      return lines.join("\n");
    } catch {
      return "";
    }
  }

  async function analyzeRunInGeminiProWeb(run) {
    if (!run) return;
    toast("Pulling splits, HR zones & cardiac drift...");
    const deep = await fetchActivityDeepSummaryWeb(run);
    const u = unitLabel();
    const maxHr = resolveEffectiveMaxHr(state.runs);
    const spm = run.avgCadence > 0 ? (run.avgCadence < 120 ? run.avgCadence * 2 : run.avgCadence) : 0;
    const lines = [
      `You are an elite, evidence-based running coach. Perform a deep, specific analysis of this exact Garmin run using the telemetry, splits, HR zones, weather, and recovery below. Use ${u} and min/${u}.`,
      "",
      "=== TARGET RUN SUMMARY ===",
      `Run: ${run.name} (${run.sportType}) | Date: ${run.date}`,
      `Distance: ${fmtDistance(run.distance)} | Avg Pace: ${fmtPace(runPaceSec(run))} | Moving: ${fmtDuration(run.movingTime)} | Elapsed: ${fmtDuration(run.elapsedTime)}`,
      `Heart Rate: Avg ${fmtHr(run.avgHr)}${run.avgHr > 40 ? ` (${Math.round((run.avgHr / maxHr) * 100)}% Max HR)` : ""} | Max ${fmtHr(run.maxHr)} | Max HR ref: ${Math.round(maxHr)} bpm`,
      `Elevation: +${fmtElevation(run.elevation)} | Cadence: ${spm > 0 ? `${Math.round(spm)} spm` : "--"} | Eff: ${runEfficiency(run).toFixed(2)} m/beat | Load: ${run.load > 0 ? Math.round(run.load) : "--"}`
    ];
    if (hasWeather(run)) {
      lines.push(`Weather: ${fmtTemp(run.tempC)} | Wind ${fmtWind(run.windKmh)} | Humidity ${run.humidityPct >= 0 ? Math.round(run.humidityPct) + "%" : "--"} | Rain ${run.precipMm >= 0 ? run.precipMm.toFixed(1) + "mm" : "--"}`);
    }
    if (deep) lines.push("\n=== DEEP TELEMETRY (SPLITS, HR ZONES, DRIFT & LAPS) ===\n" + deep);
    const dayW = state.wellness.find((w) => w.date === run.date);
    if (dayW) {
      lines.push(`\n=== MORNING RECOVERY (${run.date}) ===`);
      if (dayW.sleepSecs > 3600) lines.push(`Sleep: ${(dayW.sleepSecs / 3600).toFixed(1)}h${dayW.sleepScore ? ` (score ${Math.round(dayW.sleepScore)})` : ""}`);
      if (dayW.hrv > 0) lines.push(`HRV: ${Math.round(dayW.hrv)} ms`);
      if (dayW.restingHr > 25) lines.push(`Resting HR: ${Math.round(dayW.restingHr)} bpm`);
    }
    lines.push("\n=== MY QUESTION ===");
    lines.push("Please critique my pacing & split consistency, HR zone execution & cardiac drift, weather/cadence/elevation impact, and recommend what my next 1–2 runs should be.");
    const prompt = lines.join("\n");
    try { await navigator.clipboard.writeText(prompt); toast("Detailed run splits & prompt copied — paste in Gemini Pro!"); }
    catch { toast("Opening Gemini Pro..."); }
    window.open("https://gemini.google.com/app", "_blank", "noopener");
  }

  async function callGeminiOnce(apiKey, model, payload) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 75000);
    try {
      const resp = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`, {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
        body: JSON.stringify(payload),
        signal: controller.signal
      });
      const json = await resp.json().catch(() => ({}));
      if (!resp.ok) {
        const msg = json?.error?.message || `HTTP ${resp.status}`;
        const err = new Error(`Gemini API error (${resp.status}): ${msg}`);
        err.retryable = [404, 429, 500, 503].includes(resp.status);
        throw err;
      }
      const parts = json?.candidates?.[0]?.content?.parts || [];
      const text = parts.map((p) => p.text || "").join("\n").trim();
      if (!text) throw new Error("Gemini returned an empty response.");
      return text;
    } catch (e) {
      if (e.name === "AbortError") {
        const err = new Error(`Timed out waiting for ${model}.`);
        err.retryable = true;
        throw err;
      }
      throw e;
    } finally {
      clearTimeout(timer);
    }
  }

  async function askGeminiCoach(question) {
    if ((state.prefs.coachMode || "pro") === "pro") {
      toast("Fetching latest run splits & full dossier...");
      let dossier = buildCoachContext();
      if (state.runs.length && state.prefs.intervalsKey) {
        const deep = await fetchActivityDeepSummaryWeb(state.runs[0]);
        if (deep) {
          dossier += `\n\n=== LATEST RUN DEEP TELEMETRY (${state.runs[0].date} — ${state.runs[0].name}) ===\n${deep}`;
        }
      }
      const fullPrompt = `${dossier}\n\n=== MY QUESTION ===\n${question}`;
      try {
        await navigator.clipboard.writeText(fullPrompt);
        toast("Detailed stats, splits & question copied — paste into Gemini Pro!");
      } catch {
        toast("Opening Gemini Pro — copy your stats with 'Copy Stats Dossier' if clipboard was blocked.");
      }
      state.chat.push({ isUser: true, text: question });
      state.chat.push({
        isUser: false,
        text: `Opened gemini.google.com with your 12-week log, 35 detailed runs, 14-day Garmin recovery & latest run splits copied to clipboard. Just paste and send in Gemini Pro!`
      });
      renderChat();
      window.open("https://gemini.google.com/app", "_blank", "noopener");
      return;
    }

    const key = state.prefs.geminiKey.trim();
    if (!key) {
      toast("Add your Gemini API key in You → Settings, or switch to 'Gemini Pro (Web/App)'.");
      switchTab("settings");
      return;
    }
    if (state.isSendingChat) return;

    state.chat.push({ isUser: true, text: question });
    renderChat();
    state.isSendingChat = true;
    $("btnCoachSend").disabled = true;
    const statusEl = $("coachStatus");
    statusEl.classList.remove("hidden");

    const cleanTurns = [];
    for (const msg of state.chat.slice(-14)) {
      if (!msg.isUser && (msg.text.startsWith("Could not reach Gemini:") || cleanTurns.length === 0)) continue;
      const role = msg.isUser ? "user" : "model";
      if (cleanTurns.length && cleanTurns[cleanTurns.length - 1].role === role) {
        cleanTurns[cleanTurns.length - 1].parts.push({ text: msg.text });
      } else {
        cleanTurns.push({ role, parts: [{ text: msg.text }] });
      }
    }

    const payload = {
      system_instruction: { parts: [{ text: buildCoachContext() }] },
      contents: cleanTurns,
      generationConfig: { temperature: 0.5, maxOutputTokens: 2048 }
    };

    const primary = (state.prefs.geminiModel || DEFAULT_GEMINI_MODEL).trim();
    const candidates = [primary, "gemini-flash-latest", "gemini-flash-lite-latest"].filter((v, i, a) => a.indexOf(v) === i);

    try {
      let answer = null;
      let usedModel = primary;
      let lastErr = null;
      for (let i = 0; i < candidates.length; i++) {
        const m = candidates[i];
        statusEl.textContent = i === 0 ? `Thinking with ${m}...` : `${primary} busy — trying ${m}...`;
        try {
          answer = await callGeminiOnce(key, m, payload);
          usedModel = m;
          break;
        } catch (e) {
          lastErr = e;
          if (!e.retryable) throw e;
        }
      }
      if (!answer) throw lastErr || new Error("No Gemini model was available.");
      const finalReply = usedModel === primary ? answer : `${answer}\n\n(Answered via ${usedModel} while ${primary} was busy.)`;
      state.chat.push({ isUser: false, text: finalReply });
    } catch (e) {
      state.chat.push({ isUser: false, text: `Could not reach Gemini: ${e.message}` });
    } finally {
      state.isSendingChat = false;
      $("btnCoachSend").disabled = false;
      statusEl.classList.add("hidden");
      renderChat();
    }
  }

  // ---------- Rendering ----------
  function fmtCompareHtml(prevLabel, curr, prev) {
    if (!prev.count && prev.dist <= 0) {
      return `vs ${prevLabel}: no runs recorded`;
    }
    const diff = curr.dist - prev.dist;
    const sign = diff >= 0 ? "+" : "-";
    const cls = diff >= 0 ? "up" : "down";
    const pct = prev.dist > 100 ? ` (${diff >= 0 ? "+" : ""}${Math.round((diff / prev.dist) * 100)}%)` : "";
    return `vs ${prevLabel}: ${fmtDistance(prev.dist)} (${prev.count} runs) &bull; <span class="${cls}">${sign}${fmtDistance(Math.abs(diff))}${pct}</span>`;
  }

  function renderProgress() {
    const today = todayYmd();
    const now = new Date();
    const weekStart = mondayOf(today);
    const prevWkStartDate = new Date(weekStart + "T12:00:00");
    prevWkStartDate.setDate(prevWkStartDate.getDate() - 7);
    const prevWkEndDate = new Date(weekStart + "T12:00:00");
    prevWkEndDate.setDate(prevWkEndDate.getDate() - 1);
    const toYmd = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
    const prevWeekStart = toYmd(prevWkStartDate);
    const prevWeekEnd = toYmd(prevWkEndDate);

    const thisMonth = today.slice(0, 7);
    const prevMonthDate = new Date(now.getFullYear(), now.getMonth() - 1, 1);
    const prevMonthYm = `${prevMonthDate.getFullYear()}-${String(prevMonthDate.getMonth() + 1).padStart(2, "0")}`;
    const prevMonthName = prevMonthDate.toLocaleDateString("en-US", { month: "short" });

    const thisYear = today.slice(0, 4);
    const prevYear = String(now.getFullYear() - 1);

    const wkRunsList = state.runs.filter((r) => r.date >= weekStart && r.date <= today);
    const prevWkRuns = state.runs.filter((r) => r.date >= prevWeekStart && r.date <= prevWeekEnd);
    const moRunsList = state.runs.filter((r) => r.date.startsWith(thisMonth));
    const prevMoRuns = state.runs.filter((r) => r.date.startsWith(prevMonthYm));
    const yrRunsList = state.runs.filter((r) => r.date.startsWith(thisYear));
    const prevYrRuns = state.runs.filter((r) => r.date.startsWith(prevYear));

    const wkSum = computeSummary(wkRunsList);
    const prevWkSum = computeSummary(prevWkRuns);
    const moSum = computeSummary(moRunsList);
    const prevMoSum = computeSummary(prevMoRuns);
    const yrSum = computeSummary(yrRunsList);
    const prevYrSum = computeSummary(prevYrRuns);
    const allSum = computeSummary(state.runs);

    $("wkRuns").textContent = wkSum.count;
    $("wkTime").textContent = fmtDuration(wkSum.moving);
    $("wkDistance").textContent = fmtDistance(wkSum.dist);
    $("wkCompare").innerHTML = fmtCompareHtml("Last Week", wkSum, prevWkSum);

    $("moRuns").textContent = moSum.count;
    $("moTime").textContent = fmtDuration(moSum.moving);
    $("moDistance").textContent = fmtDistance(moSum.dist);
    $("moCompare").innerHTML = fmtCompareHtml(prevMonthName, moSum, prevMoSum);

    $("yrRuns").textContent = yrSum.count;
    $("yrTime").textContent = fmtDuration(yrSum.moving);
    $("yrDistance").textContent = fmtDistance(yrSum.dist);
    $("yrCompare").innerHTML = fmtCompareHtml(prevYear, yrSum, prevYrSum);

    $("allRuns").textContent = allSum.count;
    $("allTime").textContent = fmtDuration(allSum.moving);
    $("allDistance").textContent = fmtDistance(allSum.dist);
    const yrCount = new Set(state.runs.map((r) => r.date.slice(0, 4))).size;
    $("allCompare").textContent = yrCount > 0 ? `Across ${yrCount} ${yrCount === 1 ? "year" : "years"} • Avg ${fmtDistance(allSum.dist / yrCount)}/yr` : "";

    if (state.prefs.intervalsKey) {
      const who = state.prefs.athleteName || "Garmin Sync Ready";
      $("syncStatusLine").textContent = `${who} • ${state.runs.length} runs • Synced ${fmtTimestamp(state.prefs.lastSyncMs)}`;
      $("syncSubtitle").textContent = "Auto-syncs on open, or click Sync anytime.";
      $("btnDashSync").textContent = "Sync";
    } else {
      $("syncStatusLine").textContent = state.runs.length ? `${state.runs.length} runs stored locally` : "Not connected yet";
      $("syncSubtitle").textContent = "Connect free Garmin sync via Intervals.icu in You → Settings.";
      $("btnDashSync").textContent = "Connect";
    }

    const periodLabel = state.period === "week" ? "This Week"
      : state.period === "month" ? "This Month"
      : state.period === "year" ? "This Year" : "All Time";

    const filtered = state.period === "week" ? wkRunsList
      : state.period === "month" ? moRunsList
      : state.period === "year" ? yrRunsList
      : state.runs;

    const sum = computeSummary(filtered);
    $("statDistance").textContent = fmtDistance(sum.dist);
    $("statRuns").textContent = sum.count;
    $("statPace").textContent = fmtPace(sum.avgPaceSec);
    $("statHrElev").textContent = `${sum.hrCount ? fmtHr(sum.avgHr) : "-- bpm"}\n+${fmtElevation(sum.elev)}`;

    // Wellness — tied to the selected Detailed Breakdown period!
    $("healthPeriodTitle").textContent = `Garmin Health & Readiness (${periodLabel})`;
    const filteredWell = state.period === "week" ? state.wellness.filter((w) => w.date >= weekStart && w.date <= today)
      : state.period === "month" ? state.wellness.filter((w) => w.date.startsWith(thisMonth))
      : state.period === "year" ? state.wellness.filter((w) => w.date.startsWith(thisYear))
      : state.wellness;

    const ws = computeWellnessSummary(filteredWell, filtered, state.runs, state.wellness);
    $("healthVo2").textContent = ws.avgVo2 ? `${ws.avgVo2.toFixed(1)}${ws.vo2Est ? " (est)" : ""}` : "--";
    $("healthRhr").textContent = ws.avgRhr ? `${Math.round(ws.avgRhr)} bpm` : "--";
    $("healthHrv").textContent = ws.avgHrv ? `${Math.round(ws.avgHrv)} ms` : "--";
    if (ws.avgSleepScore || ws.avgSleepHrs) {
      const parts = [];
      if (ws.avgSleepHrs) parts.push(`${ws.avgSleepHrs.toFixed(1)}h`);
      if (ws.avgSleepScore) parts.push(`Score ${Math.round(ws.avgSleepScore)}`);
      $("healthSleep").textContent = parts.join(" • ");
    } else {
      $("healthSleep").textContent = "--";
    }

    // Personal Bests
    const prs = computePersonalBests(state.runs);
    const prEl = $("prList");
    if (!prs.length) {
      prEl.textContent = "Sync runs of 5K or longer to see your all-time Personal Bests.";
    } else {
      const f = state.prefs.useMiles ? 1.609344 : 1;
      prEl.innerHTML = prs
        .map((p) => `<div><strong>${p.label}:</strong> ${fmtDuration(p.estSec)} (${fmtPace(p.paceSecPerKm * f)}) — ${fmtDate(p.run.date)}</div>`)
        .join("");
    }

    // Load & Insights
    const loadEl = $("loadSummary");
    if (!state.runs.length) {
      loadEl.textContent = "Sync your Garmin runs in You → Settings to see volume ramp, streaks, and aerobic efficiency.";
    } else {
      const ins = computeInsights(state.runs);
      const ramp = ins.acwr <= 0.01 ? "Building baseline"
        : ins.acwr < 0.8 ? "Recovery / light week"
        : ins.acwr <= 1.3 ? "Optimal build zone"
        : ins.acwr <= 1.5 ? "High ramp — watch fatigue"
        : "Very sharp spike — consider extra rest";
      const rows = [
        `• <strong>Last 7 days:</strong> ${fmtDistance(ins.last7)} (28d weekly avg: ${fmtDistance(ins.wkAvg28)})`,
        `• <strong>Load ratio (ACWR):</strong> ${ins.acwr.toFixed(2)} — ${ramp}`,
        `• <strong>Weekly streak:</strong> ${ins.currentStreak} weeks current (${ins.longestStreak} longest)`
      ];
      if (ins.recEff > 0) {
        const delta = ins.oldEff > 0 ? ` (${ins.effDeltaPct >= 0 ? "+" : ""}${ins.effDeltaPct.toFixed(1)}% vs prior 90d)` : "";
        rows.push(`• <strong>Aerobic efficiency (90d):</strong> ${ins.recEff.toFixed(2)} m/beat${delta}`);
      }
      loadEl.innerHTML = rows.join("<br />");
    }

    // Period Highlights
    const hiEl = $("periodHighlights");
    if (!filtered.length) {
      hiEl.textContent = "No runs recorded in this period yet.";
    } else {
      const rows = [`• <strong>Total moving time:</strong> ${fmtDuration(sum.moving)}`];
      if (sum.longest) rows.push(`• <strong>Longest run:</strong> ${fmtDistance(sum.longest.distance)} (${fmtDate(sum.longest.date)})`);
      if (sum.fastest) rows.push(`• <strong>Fastest 5K+ run:</strong> ${fmtPace(runPaceSec(sum.fastest))} over ${fmtDistance(sum.fastest.distance)} (${fmtDate(sum.fastest.date)})`);
      if (sum.climb && sum.climb.elevation > 0) rows.push(`• <strong>Biggest climb:</strong> +${fmtElevation(sum.climb.elevation)} (${escapeHtml(sum.climb.name)})`);
      hiEl.innerHTML = rows.join("<br />");
    }
  }

  function cssVar(name) {
    return getComputedStyle(document.body).getPropertyValue(name).trim();
  }

  function mountChart(key, canvasId, config) {
    if (state.charts[key]) {
      state.charts[key].destroy();
    }
    const ctx = $(canvasId).getContext("2d");
    state.charts[key] = new Chart(ctx, config);
  }

  function renderCharts() {
    const empty = $("chartsEmpty");
    const u = unitLabel();
    const rangeLabel = state.chartMonths === 12 ? "12 Months" : state.chartMonths === 24 ? "2 Years" : "All Years";
    $("titlePaceHr").textContent = `Heart Rate vs. Pace (${rangeLabel})`;
    $("titleYearly").textContent = `Yearly Distance (${u})`;
    $("titleCumulative").textContent = `Cumulative Year Comparison (${u})`;
    $("titleMonthly").textContent = `Monthly Distance — ${rangeLabel} (${u})`;

    if (!state.runs.length) {
      empty.classList.remove("hidden");
      Object.values(state.charts).forEach((c) => c.destroy());
      state.charts = {};
      $("hrZoneTable").innerHTML = `<p class="muted">Sync runs with heart rate data to compare your pace in each HR zone.</p>`;
      return;
    }
    empty.classList.add("hidden");

    const blue = cssVar("--blue");
    const cyan = cssVar("--cyan");
    const indigo = cssVar("--indigo");
    const slate = cssVar("--slate");
    const textSec = cssVar("--text-secondary");
    const gridCol = cssVar("--divider");

    const monthly = computeMonthlyRuns(state.runs, state.chartMonths);
    const labels = monthly.map((m) => m.label);

    // 1. Heart Rate vs Pace Over Time
    const paceData = monthly.map((m) => {
      const dist = distInUnit(m.dist);
      if (dist <= 0.01 || m.moving <= 0) return null;
      const pMin = (m.moving / dist) / 60;
      return pMin > 1 && pMin < 20 ? +pMin.toFixed(2) : null;
    });
    const hrData = monthly.map((m) => (m.hrSec > 0 ? +(m.hrSum / m.hrSec).toFixed(1) : null));

    mountChart("paceHr", "chartPaceHr", {
      type: "line",
      data: {
        labels,
        datasets: [
          {
            label: `Avg Pace (min/${u}, faster ↑)`,
            data: paceData,
            yAxisID: "yPace",
            borderColor: blue,
            backgroundColor: blue,
            borderWidth: 2.6,
            tension: 0.3,
            spanGaps: true,
            pointRadius: monthly.length > 24 ? 2 : 3.5
          },
          {
            label: "Avg HR (bpm, easier ↓)",
            data: hrData,
            yAxisID: "yHr",
            borderColor: indigo,
            backgroundColor: indigo,
            borderWidth: 2.2,
            tension: 0.3,
            spanGaps: true,
            pointRadius: monthly.length > 24 ? 2 : 3
          }
        ]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        interaction: { mode: "index", intersect: false },
        plugins: {
          legend: { labels: { color: textSec } },
          tooltip: {
            callbacks: {
              label: (ctx) => ctx.dataset.yAxisID === "yPace"
                ? `Avg Pace: ${fmtPaceShort(ctx.parsed.y)} /${u}`
                : `Avg HR: ${Math.round(ctx.parsed.y)} bpm`
            }
          }
        },
        scales: {
          x: { ticks: { color: textSec, maxTicksLimit: 9 }, grid: { display: false } },
          yPace: {
            type: "linear",
            position: "left",
            reverse: true,
            ticks: { color: blue, callback: (v) => fmtPaceShort(v) },
            grid: { color: gridCol }
          },
          yHr: {
            type: "linear",
            position: "right",
            ticks: { color: indigo },
            grid: { drawOnChartArea: false }
          }
        }
      }
    });

    // 2. Aerobic Efficiency
    const ins = computeInsights(state.runs);
    if (ins.recEff > 0) {
      $("efficiencySummary").textContent = ins.oldEff > 0
        ? `Last 90d: ${ins.recEff.toFixed(2)} m/beat (${ins.effDeltaPct >= 0 ? "+" : ""}${ins.effDeltaPct.toFixed(1)}% vs prior 90d) — higher is fitter`
        : `Last 90d: ${ins.recEff.toFixed(2)} meters per heartbeat — higher is fitter`;
    } else {
      $("efficiencySummary").textContent = "Needs runs with heart rate data to compute aerobic efficiency.";
    }

    const effData = monthly.map((m) => (m.effSec > 0 ? +(m.effSum / m.effSec).toFixed(3) : null));
    mountChart("eff", "chartEfficiency", {
      type: "line",
      data: {
        labels,
        datasets: [{
          label: "Meters / Heartbeat",
          data: effData,
          borderColor: cyan,
          backgroundColor: "rgba(0, 163, 191, 0.14)",
          fill: true,
          borderWidth: 2.5,
          tension: 0.3,
          spanGaps: true,
          pointRadius: monthly.length > 24 ? 2 : 3.5
        }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: { legend: { display: false } },
        scales: {
          x: { ticks: { color: textSec, maxTicksLimit: 8 }, grid: { display: false } },
          y: { ticks: { color: textSec, callback: (v) => Number(v).toFixed(2) }, grid: { color: gridCol } }
        }
      }
    });

    // 3. Pace by HR Zone
    const zones = computeHrZoneComparison(state.runs);
    const zEl = $("hrZoneTable");
    if (!zones.length) {
      zEl.innerHTML = `<p class="muted">Sync runs with heart rate data to compare your pace in each HR zone.</p>`;
    } else {
      const f = state.prefs.useMiles ? 1.609344 : 1;
      zEl.innerHTML = zones.map((z) => {
        let paces = "";
        let badge = "";
        if (z.recentN > 0 && z.olderN > 0) {
          const rec = z.recentPaceKm * f;
          const old = z.olderPaceKm * f;
          const diff = Math.round(rec - old);
          paces = `${fmtPace(rec)} <span class="muted">vs ${fmtPace(old)}</span>`;
          if (diff <= -2) badge = `<span class="badge badge-good">${Math.abs(diff)}s /${u} faster</span>`;
          else if (diff >= 2) badge = `<span class="badge badge-warn">+${diff}s /${u}</span>`;
          else badge = `<span class="badge badge-neutral">steady</span>`;
        } else if (z.recentN > 0) {
          paces = `${fmtPace(z.recentPaceKm * f)} (${z.recentN} recent)`;
        } else {
          paces = `${fmtPace(z.olderPaceKm * f)} (${z.olderN} prior)`;
        }
        return `<div class="zone-row"><div><div class="zone-name">${z.label}</div><div class="zone-paces">${paces}</div></div>${badge}</div>`;
      }).join("");
    }

    // 3B. Weather Impact on Pace & HR
    const wa = computeWeatherAnalysis(state.runs);
    const wxEl = $("weatherBreakdown");
    if (wa.count === 0) {
      $("weatherChartNote").textContent = "Enter your Home City in You → Settings and click Fetch Historical Weather to analyze temperature, wind & rain.";
      wxEl.innerHTML = `<p class="muted">No weather matched yet.</p>`;
      if (state.charts.weatherEff) { state.charts.weatherEff.destroy(); delete state.charts.weatherEff; }
    } else {
      $("weatherChartNote").textContent = `Based on ${wa.count} runs matched with hourly weather (Aerobic Efficiency chart on right).`;
      const f = state.prefs.useMiles ? 1.609344 : 1;
      const rows = [];
      const barLabels = [];
      const barVals = [];
      for (const b of wa.tempBands) {
        if (b.count > 0) {
          rows.push(`<div class="zone-row"><div><div class="zone-name">${b.label}</div><div class="zone-paces">${fmtPace(b.avgPaceKm * f)} &bull; HR ${fmtHr(b.avgHr)}</div></div><span class="badge badge-neutral">${b.count} runs</span></div>`);
          if (b.avgEff > 0) { barLabels.push(b.shortLabel); barVals.push(+b.avgEff.toFixed(2)); }
        }
      }
      if (wa.windy.count > 0 && wa.calm.count > 0) {
        rows.push(`<div class="zone-row"><div><div class="zone-name">Wind Comparison</div><div class="zone-paces">${wa.windy.shortLabel}: ${fmtPace(wa.windy.avgPaceKm * f)} (${fmtHr(wa.windy.avgHr)}) vs ${wa.calm.shortLabel}: ${fmtPace(wa.calm.avgPaceKm * f)} (${fmtHr(wa.calm.avgHr)})</div></div></div>`);
      }
      if (wa.wet.count > 0 && wa.dry.count > 0) {
        rows.push(`<div class="zone-row"><div><div class="zone-name">Rain Comparison</div><div class="zone-paces">Wet (${wa.wet.count}): ${fmtPace(wa.wet.avgPaceKm * f)} vs Dry (${wa.dry.count}): ${fmtPace(wa.dry.avgPaceKm * f)}</div></div></div>`);
      }
      wxEl.innerHTML = rows.join("");

      mountChart("weatherEff", "chartWeatherEff", {
        type: "bar",
        data: {
          labels: barLabels,
          datasets: [{ label: "Aerobic Efficiency (m/beat)", data: barVals, backgroundColor: blue, borderRadius: 6 }]
        },
        options: {
          responsive: true,
          maintainAspectRatio: false,
          plugins: { legend: { display: false } },
          scales: {
            x: { ticks: { color: textSec }, grid: { display: false } },
            y: { ticks: { color: textSec, callback: (v) => Number(v).toFixed(2) }, grid: { color: gridCol } }
          }
        }
      });
    }

    // 4. Wellness Chart
    const mWellObj = computeMonthlyWellness(state.wellness, state.runs, state.chartMonths);
    const mWell = mWellObj.points;
    const vo2Label = mWellObj.isEstimatedVo2 ? "Est. VO2 Max" : "VO2 Max";
    const vo2Vals = mWell.map((m) => (m.vo2N ? +(m.vo2Sum / m.vo2N).toFixed(1) : null));
    const rhrVals = mWell.map((m) => (m.rhrN ? +(m.rhrSum / m.rhrN).toFixed(1) : null));
    const hasWell = vo2Vals.some((v) => v !== null) || rhrVals.some((v) => v !== null);
    $("wellnessChartNote").textContent = hasWell
      ? `Blue = ${vo2Label} (left) • Cyan = Resting HR bpm (right)`
      : "Sync with Intervals.icu in You → Settings to see VO2 Max & Resting HR trends.";

    mountChart("wellness", "chartWellness", {
      type: "line",
      data: {
        labels: mWell.map((m) => m.label),
        datasets: [
          {
            label: vo2Label,
            data: vo2Vals,
            yAxisID: "yVo2",
            borderColor: blue,
            backgroundColor: blue,
            borderWidth: 2.5,
            tension: 0.3,
            spanGaps: true,
            pointRadius: 3
          },
          {
            label: "Resting HR (bpm)",
            data: rhrVals,
            yAxisID: "yRhr",
            borderColor: cyan,
            backgroundColor: cyan,
            borderWidth: 2.2,
            tension: 0.3,
            spanGaps: true,
            pointRadius: 3
          }
        ]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        interaction: { mode: "index", intersect: false },
        plugins: { legend: { labels: { color: textSec } } },
        scales: {
          x: { ticks: { color: textSec, maxTicksLimit: 9 }, grid: { display: false } },
          yVo2: { type: "linear", position: "left", ticks: { color: blue }, grid: { color: gridCol } },
          yRhr: { type: "linear", position: "right", ticks: { color: cyan }, grid: { drawOnChartArea: false } }
        }
      }
    });

    // 5. Yearly Distance
    const yearlyMap = new Map();
    for (const r of state.runs) {
      const y = r.date.slice(0, 4);
      yearlyMap.set(y, (yearlyMap.get(y) || 0) + distInUnit(r.distance));
    }
    const years = Array.from(yearlyMap.keys()).sort();
    mountChart("yearly", "chartYearly", {
      type: "bar",
      data: {
        labels: years,
        datasets: [{ label: `Distance (${u})`, data: years.map((y) => Math.round(yearlyMap.get(y))), backgroundColor: blue, borderRadius: 6 }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: { legend: { display: false } },
        scales: {
          x: { ticks: { color: textSec }, grid: { display: false } },
          y: { beginAtZero: true, ticks: { color: textSec }, grid: { color: gridCol } }
        }
      }
    });

    // 6. Cumulative Year Comparison (last 4 years)
    const monthNames = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    const recentYears = years.slice(-4);
    const palette = [slate, indigo, cyan, blue];
    const cumSets = recentYears.map((y, idx) => {
      const mBuckets = new Array(12).fill(0);
      for (const r of state.runs) {
        if (r.date.startsWith(y)) {
          const m = parseInt(r.date.slice(5, 7), 10) - 1;
          if (m >= 0 && m < 12) mBuckets[m] += distInUnit(r.distance);
        }
      }
      let acc = 0;
      const cum = mBuckets.map((v) => +(acc += v).toFixed(1));
      const color = palette[Math.min(palette.length - 1, Math.max(0, palette.length - recentYears.length) + idx)];
      return {
        label: y,
        data: cum,
        borderColor: color,
        backgroundColor: color,
        borderWidth: idx === recentYears.length - 1 ? 3 : 2,
        tension: 0.25,
        pointRadius: 2.5
      };
    });

    mountChart("cumulative", "chartCumulative", {
      type: "line",
      data: { labels: monthNames, datasets: cumSets },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        interaction: { mode: "index", intersect: false },
        plugins: { legend: { labels: { color: textSec } } },
        scales: {
          x: { ticks: { color: textSec }, grid: { display: false } },
          y: { beginAtZero: true, ticks: { color: textSec }, grid: { color: gridCol } }
        }
      }
    });

    // 7. Monthly Distance
    mountChart("monthly", "chartMonthly", {
      type: "bar",
      data: {
        labels,
        datasets: [{ label: `Distance (${u})`, data: monthly.map((m) => +distInUnit(m.dist).toFixed(1)), backgroundColor: cyan, borderRadius: 4 }]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        plugins: { legend: { display: false } },
        scales: {
          x: { ticks: { color: textSec, maxTicksLimit: 10 }, grid: { display: false } },
          y: { beginAtZero: true, ticks: { color: textSec }, grid: { color: gridCol } }
        }
      }
    });
  }

  function renderFeed() {
    const years = Array.from(new Set(state.runs.map((r) => r.date.slice(0, 4)))).sort().reverse();
    const chipContainer = $("feedYearChips");
    chipContainer.innerHTML = [`<button class="chip ${state.feedYear === "all" ? "active" : ""}" data-year="all">All Years</button>`]
      .concat(years.map((y) => `<button class="chip ${state.feedYear === y ? "active" : ""}" data-year="${y}">${y}</button>`))
      .join("");

    chipContainer.querySelectorAll(".chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.feedYear = btn.dataset.year;
        renderFeed();
      });
    });

    const q = state.feedSearch.toLowerCase();
    const filtered = state.runs.filter((r) => {
      if (state.feedYear !== "all" && !r.date.startsWith(state.feedYear)) return false;
      if (q && !`${r.name} ${r.date} ${r.sportType}`.toLowerCase().includes(q)) return false;
      return true;
    });

    const totalM = filtered.reduce((a, r) => a + r.distance, 0);
    $("feedCount").textContent = `${filtered.length} activities • ${fmtDistance(totalM)}`;

    const athlete = state.prefs.athleteName || "Stravo Runner";
    const init = initialsOf(athlete);
    const listEl = $("feedList");

    if (!filtered.length) {
      listEl.innerHTML = `<div class="card empty-banner">No matching activities found.</div>`;
      return;
    }

    listEl.innerHTML = filtered.slice(0, 200).map((r) => {
      const meta = [`Elev Gain: +${fmtElevation(r.elevation)}`];
      if (r.avgHr > 40) meta.push(`Avg HR: ${fmtHr(r.avgHr)}`);
      if (hasWeather(r)) {
        let wxTag = fmtTemp(r.tempC);
        if (r.windKmh >= 0) wxTag += ` / ${fmtWind(r.windKmh)}`;
        if (r.precipMm >= 0.3) wxTag += " • Rain";
        meta.push(wxTag);
      } else if (r.load > 0) {
        meta.push(`Load: ${Math.round(r.load)}`);
      }
      return `
        <article class="run-card" data-run-id="${escapeHtml(r.id)}">
          <div class="run-header">
            <div class="avatar">${escapeHtml(init)}</div>
            <div>
              <div class="run-athlete">${escapeHtml(athlete)}</div>
              <div class="run-date">${fmtDate(r.date)} &bull; ${escapeHtml(r.sportType)}</div>
            </div>
          </div>
          <div class="run-title">${escapeHtml(r.name)}</div>
          <div class="run-metrics">
            <div class="run-metric">
              <span class="stat-label">Distance</span>
              <span class="run-metric-val accent">${fmtDistance(r.distance)}</span>
            </div>
            <div class="run-metric">
              <span class="stat-label">Pace</span>
              <span class="run-metric-val">${fmtPace(runPaceSec(r))}</span>
            </div>
            <div class="run-metric">
              <span class="stat-label">Time</span>
              <span class="run-metric-val">${fmtDuration(r.movingTime)}</span>
            </div>
          </div>
          <div class="run-meta">${meta.join(" &bull; ")}</div>
        </article>`;
    }).join("");

    listEl.querySelectorAll(".run-card").forEach((card) => {
      card.addEventListener("click", () => {
        const run = state.runs.find((x) => String(x.id) === card.dataset.runId);
        if (run) openRunModal(run);
      });
    });
  }

  function openRunModal(run) {
    $("modalTitle").textContent = run.name;
    const spm = run.avgCadence > 0 ? (run.avgCadence < 120 ? run.avgCadence * 2 : run.avgCadence) : 0;
    const eff = runEfficiency(run);
    const items = [
      ["Date", fmtDate(run.date)],
      ["Sport", run.sportType],
      ["Distance", fmtDistance(run.distance)],
      ["Avg Pace", fmtPace(runPaceSec(run))],
      ["Moving Time", fmtDuration(run.movingTime)],
      ["Elapsed Time", fmtDuration(run.elapsedTime)],
      ["Elevation Gain", `+${fmtElevation(run.elevation)}`],
      ["Avg Heart Rate", fmtHr(run.avgHr)],
      ["Max Heart Rate", fmtHr(run.maxHr)],
      ["Cadence", spm > 0 ? `${Math.round(spm)} spm` : "--"],
      ["Aerobic Efficiency", eff > 0 ? `${eff.toFixed(2)} m/beat` : "--"],
      ["Training Load", run.load > 0 ? `${Math.round(run.load)}` : "--"]
    ];
    if (hasWeather(run)) {
      items.push(["Temperature", `${fmtTemp(run.tempC)}${run.feelsLikeC > -90 ? ` (Feels ${fmtTemp(run.feelsLikeC)})` : ""}`]);
      if (run.windKmh >= 0) items.push(["Wind", fmtWind(run.windKmh)]);
      if (run.humidityPct >= 0) items.push(["Humidity", `${Math.round(run.humidityPct)}%`]);
      if (run.precipMm >= 0) items.push(["Rain", `${run.precipMm.toFixed(1)} mm`]);
    }
    $("modalBody").innerHTML = items.map(([k, v]) => `<div class="modal-kv"><span>${k}</span><strong>${escapeHtml(String(v))}</strong></div>`).join("");
    const analyzeBtn = $("btnAnalyzeRunPro");
    if (analyzeBtn) analyzeBtn.onclick = () => analyzeRunInGeminiProWeb(run);
    $("runModal").classList.remove("hidden");
  }

  function renderChat() {
    const mode = state.prefs.coachMode || "pro";
    const modeChips = $("coachModeChips");
    if (modeChips) {
      modeChips.querySelectorAll(".chip").forEach((b) => {
        b.classList.toggle("active", b.dataset.coachMode === mode);
      });
    }
    const sendBtn = $("btnCoachSend");
    if (sendBtn) sendBtn.textContent = mode === "pro" ? "Ask Pro" : "Ask";

    if (!state.chat.length) {
      const msg = mode === "pro"
        ? `Gemini Pro mode (${state.runs.length} runs loaded).\n\nTap any prompt above or type your own question — Stravo will copy your full Garmin stats, HR-vs-pace trends, health & weather dossier to your clipboard and open gemini.google.com for your Google AI Pro!`
        : (state.prefs.geminiKey
          ? `In-App API mode (${state.runs.length} runs loaded). Tap a prompt above or ask about your HR vs. pace trends, VO2 Max, mileage ramp, or next week's plan!`
          : `In-App API mode (${state.runs.length} runs loaded).\n\nPaste a Gemini API key in You → Settings, or switch back to 'Gemini Pro (Web/App)' above.`);
      state.chat.push({ isUser: false, text: msg });
    }
    const container = $("chatMessages");
    container.innerHTML = state.chat.map((m) => `<div class="bubble ${m.isUser ? "user" : "coach"}">${escapeHtml(m.text)}</div>`).join("");
    container.scrollTop = container.scrollHeight;
  }

  function renderSettings() {
    $("toggleMiles").checked = state.prefs.useMiles;
    $("toggleDark").checked = state.prefs.darkMode;
    $("inputIntervalsKey").value = state.prefs.intervalsKey;
    $("inputProfileAge").value = state.prefs.profileAge > 0 ? state.prefs.profileAge : "";
    $("inputProfileSex").value = state.prefs.profileSex || "";
    $("inputProfileMaxHr").value = state.prefs.profileMaxHr > 0 ? state.prefs.profileMaxHr : "";
    $("inputProfileGoal").value = state.prefs.profileGoal || "";
    $("inputProfileDays").value = state.prefs.profileDays || "";
    $("inputProfileNotes").value = state.prefs.profileNotes || "";
    $("inputWeatherCity").value = state.prefs.weatherCity || "";
    $("inputGeminiKey").value = state.prefs.geminiKey;
    $("inputGeminiModel").value = state.prefs.geminiModel || DEFAULT_GEMINI_MODEL;

    const detected = detectMaxHrFromRuns(state.runs);
    const effective = resolveEffectiveMaxHr(state.runs);
    if (state.prefs.profileMaxHr >= 140) {
      $("profileDetectedMaxHr").textContent = `Using manual Max HR: ${state.prefs.profileMaxHr} bpm${detected >= 155 ? ` (detected from runs: ${Math.round(detected)} bpm)` : ""}`;
    } else if (detected >= 155) {
      $("profileDetectedMaxHr").textContent = `Auto-detected from your Garmin runs: ${Math.round(detected)} bpm`;
    } else if (state.prefs.profileAge >= 12) {
      $("profileDetectedMaxHr").textContent = `Estimated from age (Tanaka): ${Math.round(effective)} bpm`;
    } else {
      $("profileDetectedMaxHr").textContent = "Will auto-detect from Garmin runs once synced (or enter manually).";
    }

    if (state.prefs.intervalsKey) {
      const who = state.prefs.athleteName ? `Connected as ${state.prefs.athleteName}` : "API Key Saved";
      $("settingsConnStatus").textContent = `Status: ${who} • ${state.runs.length} runs (Last sync: ${fmtTimestamp(state.prefs.lastSyncMs)})`;
    } else {
      $("settingsConnStatus").textContent = `Status: Not connected • ${state.runs.length} runs stored locally`;
    }
  }

  function applyTheme() {
    document.body.classList.toggle("dark", !!state.prefs.darkMode);
  }

  function renderAll() {
    applyTheme();
    renderProgress();
    renderCharts();
    renderFeed();
    renderChat();
    renderSettings();
  }

  function switchTab(tabName) {
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.remove("active"));
    document.querySelectorAll(".nav-btn, .mnav-btn").forEach((b) => {
      b.classList.toggle("active", b.dataset.tab === tabName);
    });
    const panel = $(`tab-${tabName}`);
    if (panel) panel.classList.add("active");
    if (tabName === "charts") renderCharts();
  }

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  }

  // ---------- Event Wiring ----------
  function initEvents() {
    document.querySelectorAll(".nav-btn, .mnav-btn").forEach((b) => {
      b.addEventListener("click", () => switchTab(b.dataset.tab));
    });

    $("btnThemeToggle").addEventListener("click", () => {
      state.prefs.darkMode = !state.prefs.darkMode;
      savePrefs();
      renderAll();
    });

    const quickSync = () => {
      if (!state.prefs.intervalsKey) {
        switchTab("settings");
        toast("Add your free Intervals.icu API key to sync Garmin runs.");
      } else {
        syncIntervals(false, (msg) => { $("syncSubtitle").textContent = msg; });
      }
    };
    $("btnTopSync").addEventListener("click", quickSync);
    $("btnDashSync").addEventListener("click", quickSync);

    $("btnSaveProfile").addEventListener("click", () => {
      const age = parseInt($("inputProfileAge").value, 10);
      const maxHr = parseInt($("inputProfileMaxHr").value, 10);
      state.prefs.profileAge = isFinite(age) && age > 0 && age <= 110 ? age : 0;
      state.prefs.profileSex = $("inputProfileSex").value.trim();
      state.prefs.profileMaxHr = isFinite(maxHr) && maxHr >= 140 && maxHr <= 220 ? maxHr : 0;
      state.prefs.profileGoal = $("inputProfileGoal").value.trim();
      state.prefs.profileDays = $("inputProfileDays").value.trim();
      state.prefs.profileNotes = $("inputProfileNotes").value.trim();
      const newCity = $("inputWeatherCity").value.trim();
      if (newCity !== state.prefs.weatherCity) {
        state.prefs.weatherCity = newCity;
        state.prefs.weatherLat = null;
        state.prefs.weatherLon = null;
      }
      savePrefs();
      renderAll();
      toast("Athlete profile saved!");
    });

    $("btnFetchWeather").addEventListener("click", async () => {
      const city = $("inputWeatherCity").value.trim();
      if (!city && state.prefs.weatherLat == null) {
        toast("Enter your Home City (e.g. Swansea, UK) first.");
        return;
      }
      const st = $("weatherSyncStatus");
      st.classList.remove("hidden");
      st.textContent = "Fetching historical weather...";
      $("btnFetchWeather").disabled = true;
      try {
        const count = await enrichWeatherForRuns(city, (msg) => { st.textContent = msg; });
        const msg = count > 0
          ? `Matched weather for ${count} runs (${state.prefs.weatherCity})!`
          : `Weather is already up to date (${state.prefs.weatherCity}).`;
        st.textContent = msg;
        toast(msg);
        renderAll();
      } catch (err) {
        st.textContent = `Weather fetch failed: ${err.message}`;
        toast(st.textContent);
      } finally {
        $("btnFetchWeather").disabled = false;
      }
    });

    $("periodChips").querySelectorAll(".chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        $("periodChips").querySelectorAll(".chip").forEach((c) => c.classList.remove("active"));
        btn.classList.add("active");
        state.period = btn.dataset.period;
        renderProgress();
      });
    });

    $("chartRangeChips").querySelectorAll(".chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        $("chartRangeChips").querySelectorAll(".chip").forEach((c) => c.classList.remove("active"));
        btn.classList.add("active");
        state.chartMonths = parseInt(btn.dataset.months, 10);
        renderCharts();
      });
    });

    $("feedSearch").addEventListener("input", (e) => {
      state.feedSearch = e.target.value.trim();
      renderFeed();
    });

    $("coachModeChips")?.querySelectorAll(".chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.prefs.coachMode = btn.dataset.coachMode;
        savePrefs();
        if (state.chat.length === 1 && !state.chat[0].isUser) state.chat = [];
        renderChat();
      });
    });

    $("btnCopyCoachStats")?.addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(buildCoachContext());
        toast(`Full running & Garmin health dossier copied (${state.runs.length} runs)!`);
      } catch {
        toast("Could not access clipboard in this browser.");
      }
    });

    $("btnPromptLatestRun")?.addEventListener("click", () => {
      if (!state.runs.length) { toast("Sync your Garmin runs first!"); return; }
      analyzeRunInGeminiProWeb(state.runs[0]);
    });

    document.querySelectorAll(".prompt-chip").forEach((btn) => {
      btn.addEventListener("click", () => askGeminiCoach(btn.dataset.prompt));
    });

    $("coachForm").addEventListener("submit", (e) => {
      e.preventDefault();
      const q = $("coachInput").value.trim();
      if (!q) return;
      $("coachInput").value = "";
      askGeminiCoach(q);
    });

    $("toggleMiles").addEventListener("change", (e) => {
      state.prefs.useMiles = e.target.checked;
      savePrefs();
      renderAll();
    });

    $("toggleDark").addEventListener("change", (e) => {
      state.prefs.darkMode = e.target.checked;
      savePrefs();
      renderAll();
    });

    const showProg = (msg) => {
      const el = $("settingsSyncProgress");
      el.classList.remove("hidden");
      el.textContent = msg;
    };

    $("btnSaveFullSync").addEventListener("click", () => {
      state.prefs.intervalsKey = $("inputIntervalsKey").value.trim();
      savePrefs();
      syncIntervals(true, showProg);
    });

    $("btnSyncNew").addEventListener("click", () => {
      const typed = $("inputIntervalsKey").value.trim();
      if (typed) { state.prefs.intervalsKey = typed; savePrefs(); }
      syncIntervals(false, showProg);
    });

    $("btnSaveAi").addEventListener("click", () => {
      state.prefs.geminiKey = $("inputGeminiKey").value.trim();
      state.prefs.geminiModel = $("inputGeminiModel").value.trim() || DEFAULT_GEMINI_MODEL;
      savePrefs();
      toast("AI Coach settings saved!");
      if (state.chat.length === 1 && !state.chat[0].isUser) {
        state.chat = [];
        renderChat();
      }
    });

    const bindCsv = (inputId, inMiles) => {
      $(inputId).addEventListener("change", async (e) => {
        const file = e.target.files?.[0];
        if (!file) return;
        const st = $("csvStatus");
        st.classList.remove("hidden");
        st.textContent = "Importing Garmin CSV...";
        try {
          const n = await importGarminCsv(file, inMiles);
          st.textContent = n > 0 ? `Imported ${n} runs from ${file.name}!` : "No running activities found in that CSV.";
          toast(st.textContent);
        } catch (err) {
          st.textContent = `Import failed: ${err.message}`;
          toast(st.textContent);
        }
        e.target.value = "";
      });
    };
    bindCsv("csvFileKm", false);
    bindCsv("csvFileMi", true);

    $("btnClearRuns").addEventListener("click", () => {
      if (!confirm("Clear all cached runs & health entries from this browser?")) return;
      state.runs = [];
      state.wellness = [];
      saveData();
      renderAll();
      toast("Local data cleared.");
    });

    $("btnRemoveKey").addEventListener("click", () => {
      state.prefs.intervalsKey = "";
      state.prefs.athleteName = "";
      savePrefs();
      renderAll();
      toast("Removed Intervals.icu API key.");
    });

    $("btnCloseModal").addEventListener("click", () => $("runModal").classList.add("hidden"));
    $("runModal").querySelector(".modal-backdrop").addEventListener("click", () => $("runModal").classList.add("hidden"));
  }

  loadState();
  initEvents();
  renderAll();

  // Auto-sync silently on open if connected and last sync was over 30 minutes ago
  if (state.prefs.intervalsKey && Date.now() - (state.prefs.lastSyncMs || 0) >= 30 * 60 * 1000) {
    syncIntervals(false, (msg) => {
      const sub = $("syncSubtitle");
      if (sub) sub.textContent = msg;
    });
  }
})();
