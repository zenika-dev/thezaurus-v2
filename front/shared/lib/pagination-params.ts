import type { PaginationParams } from "@/shared/api";

import { inspectFilterCriteria } from "@/shared/api/filter-criteria";
import { normalizeOffice } from "./offices";

export const DEFAULT_PAGE_SIZE = 10;

export function inspectSearchQuery(query: string) {
  return query.length <= 200
    ? { query, error: undefined }
    : { query: "", error: "La recherche dépasse 200 caractères." };
}

export function inspectTalkSearchParams(query: string, rawFilters?: string | string[] | null) {
  const search = inspectSearchQuery(query);
  const { filters, errors } = inspectFilterCriteria(rawFilters, search.query);
  return { query: search.query, filters, errors: search.error ? [search.error, ...errors] : errors };
}

export function parsePaginationSearchParams(
  rawParams: { [key: string]: string | string[] | undefined },
  validStatuses?: readonly string[],
  defaultPageSize = DEFAULT_PAGE_SIZE,
  advancedTalkFilters = false
): PaginationParams {
  const pageStr = typeof rawParams.page === "string" ? rawParams.page : undefined;
  const pageSizeStr = typeof rawParams.pageSize === "string" ? rawParams.pageSize : undefined;
  const statusStr = typeof rawParams.status === "string" ? rawParams.status : undefined;
  const personalStr = typeof rawParams.personal === "string" ? rawParams.personal : undefined;

  const page = pageStr && !isNaN(Number(pageStr)) && Number(pageStr) >= 1 ? parseInt(pageStr, 10) : 1;
  const pageSizeNum = pageSizeStr && !isNaN(Number(pageSizeStr)) ? parseInt(pageSizeStr, 10) : defaultPageSize;
  const pageSize = [10, 25, 50, 100].includes(pageSizeNum) ? pageSizeNum : defaultPageSize;

  let status: string | undefined = undefined;
  if (statusStr && statusStr !== "All") {
    if (!validStatuses || validStatuses.includes(statusStr)) {
      status = statusStr;
    }
  }

  const personal = personalStr === "true" ? true : undefined;

  const query = Array.isArray(rawParams.q) ? rawParams.q[0] : rawParams.q;
  const office = Array.isArray(rawParams.office) ? rawParams.office[0] : rawParams.office;
  const search = advancedTalkFilters
    ? inspectTalkSearchParams(query ?? "", rawParams.filters)
    : { query: inspectSearchQuery(query ?? "").query, filters: [] };

  return {
    ...(search.filters.length > 0 && { filters: search.filters }),
    page: page - 1,
    pageSize,
    status,
    personal,
    q: search.query?.trim() || undefined,
    office: (advancedTalkFilters ? office : normalizeOffice(office)) || undefined,
  };
}
