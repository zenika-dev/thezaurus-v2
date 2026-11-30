"use client";

import { useEffect, useRef } from "react";

export function usePendingUrlState<T>(committed: T) {
  const pending = useRef(committed);
  useEffect(() => {
    pending.current = committed;
  }, [committed]);
  return pending;
}
