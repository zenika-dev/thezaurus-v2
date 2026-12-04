import { Office } from "@/shared/api";

export function normalizeOffice(value: string | null | undefined): string {
  const normalized = value?.trim().toLowerCase();
  return Office.find(office => office === normalized) ?? "";
}

export const agencyLabels: Record<string, string> = Object.fromEntries(
  Office.map(office => [office, office === "montreal" ? "Montréal" : office.charAt(0).toUpperCase() + office.slice(1)]),
);
