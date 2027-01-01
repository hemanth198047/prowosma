import { useContext, useEffect, useState } from "react";
import { AuthContext } from "../context/AuthContext";
import client from "../api/client";

export const MODULE_SWITCH_EVENT = "module-switches:changed";
/** Tell every open menu to ask again (the admin just flipped a feature flag). */
export const resetModuleSwitches = () => { if (typeof window !== "undefined") window.dispatchEvent(new Event(MODULE_SWITCH_EVENT)); };

/**
 * Which modules an admin switched off for the open workspace: { manufacturing: false, ... }. A module with no entry is on.
 * Until the answer arrives, or if it can't be fetched, nothing is hidden: a module the person can't use says so on its own page anyway.
 */
export function useModuleSwitches() {
  const auth = useContext(AuthContext);
  const ws = auth ? (auth.activeWorkspace?.id || "") : "-";
  const who = auth ? (auth.user?.email || auth.user?.id || "") : "-";
  const [version, setVersion] = useState(0);
  const [answer, setAnswer] = useState({ key: null, flags: {} });
  const key = `${who}|${ws}|${version}`;
  useEffect(() => {
    const again = () => setVersion((v) => v + 1);
    window.addEventListener(MODULE_SWITCH_EVENT, again);
    return () => window.removeEventListener(MODULE_SWITCH_EVENT, again);
  }, []);
  useEffect(() => {
    if (!who || !ws) return undefined;
    let live = true;
    Promise.resolve()
      .then(() => client.get("/features/switches"))
      .then((r) => { if (live) setAnswer({ key, flags: r?.data?.flags && typeof r.data.flags === "object" ? r.data.flags : {} }); })
      .catch(() => { if (live) setAnswer({ key, flags: {} }); });
    return () => { live = false; };
  }, [key, who, ws]);
  return answer.key === key ? answer.flags : {};
}
