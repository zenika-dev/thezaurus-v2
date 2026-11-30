import type { PaginationParams } from "./pagination";

export const queryKeys = {
  talks: {
    all: ["talks"] as const,
    filterOptions: () => ["talks", "filter-options"] as const,
    lists: (params?: PaginationParams) => (params ? (["talks", "list", params] as const) : (["talks", "list"] as const)),
  },
  posts: {
    all: ["posts"] as const,
    lists: (params?: PaginationParams) => (params ? (["posts", "list", params] as const) : (["posts", "list"] as const)),
  },
  conferences: {
    all: ["conferences"] as const,
    lists: () => ["conferences", "list"] as const,
  },
  events: {
    all: ["events"] as const,
    dashboard: (year: number) => ["events", "dashboard", year] as const,
  },
  profile: {
    all: ["profile"] as const,
    me: () => ["profile", "me"] as const,
    contributions: () => ["profile", "contributions"] as const,
  },
  users: {
    all: ["users"] as const,
    lists: () => ["users", "list"] as const,
    search: (query: string) => ["users", "search", query] as const,
  },
  admin: {
    all: ["admin"] as const,
    users: () => ["admin", "users"] as const,
  },
} as const;
