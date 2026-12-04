import type { FilterCriterion } from "./filter-criteria";

export interface PagedResult<T> {
  items: T[];
  total: number;
  page: number;
  pageSize: number;
  totalPages: number;
}

export interface PaginationParams {
  page?: number;
  pageSize?: number;
  status?: string;
  personal?: boolean;
  q?: string;
  office?: string;
  filters?: FilterCriterion[];
}
