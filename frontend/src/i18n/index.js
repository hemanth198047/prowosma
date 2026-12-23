// i18n setup — previously no i18n/l10n framework existed anywhere in
// this codebase; the UI was English-only with no locale-switching
// mechanism. i18next + react-i18next is the standard, most widely-used
// choice for React (not a niche pick) — see docs/I18N.md for the honest
// scope of what's actually translated as of this change versus what
// still needs conversion.
import i18n from "i18next";
import { initReactI18next } from "react-i18next";
import LanguageDetector from "i18next-browser-languagedetector";

import en from "./locales/en.json";
import es from "./locales/es.json";
import hi from "./locales/hi.json";
import te from "./locales/te.json";
import kn from "./locales/kn.json";
import ta from "./locales/ta.json";

export const SUPPORTED_LANGUAGES = [
  { code: "en", label: "English" },
  { code: "es", label: "Español" },
  { code: "hi", label: "हिन्दी" },
  { code: "te", label: "తెలుగు" },
  { code: "kn", label: "ಕನ್ನಡ" },
  { code: "ta", label: "தமிழ்" },
];

i18n
  .use(LanguageDetector)   // auto-detects from browser/localStorage, falls back to English
  .use(initReactI18next)
  .init({
    resources: {
      en: { translation: en },
      es: { translation: es },
      hi: { translation: hi },
      te: { translation: te },
      kn: { translation: kn },
      ta: { translation: ta },
    },
    fallbackLng: "en",
    interpolation: {
      escapeValue: false, // React already escapes — double-escaping would break intentional HTML-ish content
    },
    detection: {
      order: ["localStorage", "navigator"],
      caches: ["localStorage"],
    },
  });

// Right-to-left languages flip the page direction. None of the shipped languages is right-to-left; a language added later only needs its code here.
export const RTL_LANGUAGES = ["ar", "he", "fa", "ur"];
const applyDir = (lng) => { if (typeof document !== "undefined") { document.documentElement.lang = lng || "en"; document.documentElement.dir = RTL_LANGUAGES.includes((lng || "en").split("-")[0]) ? "rtl" : "ltr"; } };
i18n.on("languageChanged", applyDir);
applyDir(i18n.resolvedLanguage || i18n.language);

export default i18n;
