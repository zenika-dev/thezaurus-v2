"use client";

import { useCallback, useMemo } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import type { PaginationParams } from "@/shared/api";
import { filterSizeError, type FilterCriterion } from "@/shared/api/filter-criteria";
import { usePendingUrlState } from "./usePendingUrlState";
import { normalizeOffice } from "./offices";
import { DEFAULT_PAGE_SIZE, inspectSearchQuery, inspectTalkSearchParams } from "./pagination-params";

export interface PaginationUrlState<TStatus extends string = string> {
  page: number; // 1-indexed for UI & URL
  pageSize: number;
  status: "All" | TStatus;
  personal: boolean;
  query: string;
  office: string;
  filters: FilterCriterion[];
  filterErrors: string[];
}

export function usePaginationUrlParams<TStatus extends string>(
  validStatuses: readonly TStatus[],
  defaultPageSize = DEFAULT_PAGE_SIZE,
  advancedTalkFilters = false
) {
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const searchParamsString = searchParams ? searchParams.toString() : "";

  const state = useMemo((): PaginationUrlState<TStatus> => {
    const sp = new URLSearchParams(searchParamsString);
    const rawPage = sp.get("page");
    const numPage = rawPage ? parseInt(rawPage, 10) : 1;
    const page = isNaN(numPage) || numPage < 1 ? 1 : numPage;

    const rawSize = sp.get("pageSize");
    const numSize = rawSize ? parseInt(rawSize, 10) : defaultPageSize;
    const pageSize = [10, 25, 50, 100].includes(numSize) ? numSize : defaultPageSize;

    const rawStatus = sp.get("status");
    const status = (rawStatus && validStatuses.includes(rawStatus as TStatus)
      ? (rawStatus as TStatus)
      : ("All" as const)) as "All" | TStatus;

    const personal = sp.get("personal") === "true";

    const rawQuery = sp.get("q") ?? "";
    const search = inspectSearchQuery(rawQuery);
    const { query, filters, errors } = advancedTalkFilters
      ? inspectTalkSearchParams(rawQuery, sp.getAll("filters"))
      : { query: search.query, filters: [], errors: search.error ? [search.error] : [] };

    const rawOffice = sp.get("office");
    return {
      page, pageSize, status, personal,
      query,
      office: advancedTalkFilters ? rawOffice ?? "" : normalizeOffice(rawOffice),
      filters,
      filterErrors: errors,
    };
  }, [searchParamsString, validStatuses, defaultPageSize, advancedTalkFilters]);

  // Keep consecutive choices until navigation has committed the next URL.
  const latestStateRef = usePendingUrlState(state);

  const updateUrl = useCallback(
    (updates: Partial<PaginationUrlState<TStatus>>) => {
      const nextState: PaginationUrlState<TStatus> = {
        ...latestStateRef.current,
        ...updates,
      };
      const error = advancedTalkFilters ? filterSizeError(nextState.filters, nextState.query) : undefined;
      if (error) return error;
      latestStateRef.current = nextState;

      const nextParams = new URLSearchParams(searchParamsString);
      for (const key of ["page", "pageSize", "status", "personal", "q", "office"]) nextParams.delete(key);
      if (advancedTalkFilters) nextParams.delete("filters");

      if (nextState.page > 1) {
        nextParams.set("page", String(nextState.page));
      }

      if (nextState.pageSize !== defaultPageSize) {
        nextParams.set("pageSize", String(nextState.pageSize));
      }

      if (nextState.status !== "All") {
        nextParams.set("status", nextState.status);
      }

      if (nextState.personal) {
        nextParams.set("personal", "true");
      }

      if (nextState.query) nextParams.set("q", nextState.query);
      if (nextState.office) nextParams.set("office", nextState.office);

      if (advancedTalkFilters && nextState.filters.length > 0) nextParams.set("filters", JSON.stringify(nextState.filters));

      const qs = nextParams.toString();
      const target = `${pathname || ""}${qs ? `?${qs}` : ""}`;
      try {
        router.push(target, { scroll: false });
      } catch {
        // ignore
      }
    },
    [router, pathname, defaultPageSize, searchParamsString, latestStateRef, advancedTalkFilters]
  );

  const setStatus = useCallback((s: "All" | TStatus) => updateUrl({ status: s, page: 1 }), [updateUrl]);
  const setPersonal = useCallback((p: boolean) => updateUrl({ personal: p, page: 1 }), [updateUrl]);
  const setPage = useCallback((p: number) => updateUrl({ page: p }), [updateUrl]);
  const setPageSize = useCallback((s: number) => updateUrl({ pageSize: s, page: 1 }), [updateUrl]);
  const setQuery = useCallback((query: string) => updateUrl({ query, page: 1 }), [updateUrl]);
  const setOffice = useCallback((office: string) => updateUrl({ office, page: 1 }), [updateUrl]);
  const applyFilters = useCallback((filters: FilterCriterion[]) =>
    updateUrl({ filters, status: "All", office: "", page: 1 }), [updateUrl]);
  const resetFilters = useCallback(() => updateUrl({ status: "All", personal: false, query: "", office: "", filters: [], page: 1 }), [updateUrl]);

  const apiParams: PaginationParams = useMemo(() => ({
    ...(state.filters.length > 0 && { filters: state.filters }),
    page: state.page - 1,
    pageSize: state.pageSize,
    status: state.status === "All" ? undefined : state.status,
    personal: state.personal ? true : undefined,
    q: state.query.trim() || undefined,
    office: state.office || undefined,
  }), [state.page, state.pageSize, state.status, state.personal, state.query, state.office, state.filters]);

  return {
    page: state.page,
    pageSize: state.pageSize,
    status: state.status,
    personal: state.personal,
    query: state.query,
    office: state.office,
    setQuery,
    setOffice,
    setStatus,
    setPersonal,
    setPage,
    setPageSize,
    filters: state.filters,
    filterErrors: state.filterErrors,
    applyFilters,
    resetFilters,
    apiParams,
  };
}
