export const MAX_FILTER_CRITERIA = 32;
export const MAX_FILTER_LENGTH = 8192;
// Leave room for the path, pagination and legacy parameters in a 4 KiB HTTP request line.
const MAX_ENCODED_SEARCH_LENGTH = 3900;

export interface FilterCriterion {
  field: string;
  operator: string;
  values: string[];
}

const operators: Record<string, readonly string[]> = {
  title: ["contains"],
  description: ["contains"],
  notes: ["contains", "present", "missing"],
  slides: ["contains", "present", "missing"],
  replay: ["contains", "present", "missing"],
  status: ["oneOf"],
  conferenceStatus: ["oneOf"],
  visibility: ["oneOf"],
  office: ["oneOf"],
  format: ["oneOf"],
  speakers: ["oneOf"],
  language: ["oneOf", "present", "missing"],
  conference: ["oneOf", "present", "missing"],
  date: ["equals", "before", "after", "between", "present", "missing"],
  audience: ["equals", "atLeast", "atMost", "between", "present", "missing"],
};

function isValidDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(date.getTime()) && date.toISOString().slice(0, 10) === value;
}

function validateCriterion({ field, operator, values }: FilterCriterion) {
  if (!Object.hasOwn(operators, field) || !operators[field].includes(operator)) return false;
  if (values.some(value => !value.trim())) return false;
  if (operator === "present" || operator === "missing") return values.length === 0;
  if (operator === "oneOf") return values.length > 0 && (field !== "speakers" ||
    values.every(value => /^(email:|name:)\S/.test(value)));
  if (values.length !== (operator === "between" ? 2 : 1)) return false;
  if (field === "date") return values.every(isValidDate) && (values.length === 1 || values[0] <= values[1]);
  if (field === "audience") {
    return values.every(value => /^[+-]?\d+$/.test(value) && Number(value) >= 0 && Number(value) <= 2147483647) &&
      (values.length === 1 || Number(values[0]) <= Number(values[1]));
  }
  return true;
}

function isCriterion(value: unknown): value is FilterCriterion {
  if (value === null || typeof value !== "object") return false;
  const item = value as Partial<FilterCriterion>;
  return typeof item.field === "string" && typeof item.operator === "string" &&
    Array.isArray(item.values) && item.values.every((value: unknown) => typeof value === "string");
}

export function filterSizeError(criteria: FilterCriterion[], query = ""): string | undefined {
  if (criteria.length > MAX_FILTER_CRITERIA) return `Vous pouvez appliquer au maximum ${MAX_FILTER_CRITERIA} filtres.`;
  if (criteria.length === 0) return undefined;
  const serialized = JSON.stringify(criteria);
  if (serialized.length > MAX_FILTER_LENGTH) {
    return `Les filtres dépassent ${MAX_FILTER_LENGTH} caractères. Raccourcissez les valeurs ou retirez des filtres.`;
  }
  const params = new URLSearchParams({ filters: serialized });
  if (query.trim()) params.set("q", query.trim());
  if (params.toString().length > MAX_ENCODED_SEARCH_LENGTH) {
    return "Le lien de recherche est trop long. Raccourcissez la recherche ou les valeurs des filtres.";
  }
}

export function inspectFilterCriteria(raw: string | string[] | null | undefined, query = "") {
  const parameter = Array.isArray(raw) ? raw[0] : raw;
  const filters: FilterCriterion[] = [];
  const errors: string[] = [];
  if (!parameter) return { filters, errors };
  if (parameter.length > MAX_FILTER_LENGTH) return { filters, errors: ["Le paramètre de filtres est trop long."] };
  let value: unknown;
  try {
    value = JSON.parse(parameter);
  } catch {
    return { filters, errors: ["Le paramètre de filtres est illisible."] };
  }
  if (!Array.isArray(value)) return { filters, errors: ["Le paramètre de filtres doit contenir une liste de critères."] };
  if (value.length > MAX_FILTER_CRITERIA) return { filters, errors: [`Le lien contient plus de ${MAX_FILTER_CRITERIA} filtres.`] };

  for (const [index, item] of value.entries()) {
    if (isCriterion(item) && validateCriterion(item)) {
      filters.push({ field: item.field, operator: item.operator, values: item.values });
    } else {
      const detail = isCriterion(item) ? ` (${item.field} / ${item.operator})` : "";
      errors.push(`Critère ${index + 1}${detail} ignoré : valeur ou opérateur invalide.`);
    }
  }
  const sizeError = filterSizeError(filters, query);
  if (sizeError) return { filters: [], errors: [...errors, sizeError] };
  return { filters, errors };
}
