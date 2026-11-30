"use client";

import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from "react";
import Autocomplete from "@mui/material/Autocomplete";
import Button from "@mui/material/Button";
import Chip from "@mui/material/Chip";
import IconButton from "@mui/material/IconButton";
import { Plus } from "lucide-react";
import MenuItem from "@mui/material/MenuItem";
import TextField from "@mui/material/TextField";
import { MAX_FILTER_CRITERIA, filterSizeError, type FilterCriterion } from "@/shared/api/filter-criteria";
import { ResponsiveAutocompleteTags, responsiveTagStyles } from "./ResponsiveAutocompleteTags";

type Option = { value: string; label: string };

export type FilterField = {
  value: string;
  label: string;
  optional?: boolean;
} & (
  | { kind: "text" | "date" | "number" }
  | { kind: "choice"; options: Option[] }
  | { kind: "custom"; control: (values: string[], onChange: (values: string[]) => void) => ReactNode }
);

const operators = {
  text: [["contains", "Contient"]],
  date: [["equals", "Le"], ["before", "Avant"], ["after", "Après"], ["between", "Entre"]],
  number: [["equals", "Égal à"], ["atLeast", "Au moins"], ["atMost", "Au plus"], ["between", "Entre"]],
  choice: [["oneOf", "Parmi"]],
  custom: [["oneOf", "Parmi"]],
};

export function FilterChoices({ options, values, onChange, label }: {
  options: Option[];
  values: string[];
  onChange: (values: string[]) => void;
  label: string;
}) {
  const selected = values.map(value => options.find(option => option.value === value) ?? { value, label: value });
  return (
    <ResponsiveAutocompleteTags count={selected.length} samplesKey={JSON.stringify(selected.map(item => item.label))} samples={
      selected.map(item => <Chip key={item.value} label={item.label} onDelete={() => undefined} />)
    }>
      {limitTags => <Autocomplete
        multiple
        disableCloseOnSelect
        limitTags={limitTags}
        sx={responsiveTagStyles}
        options={[...options, ...selected.filter(item => !options.some(option => option.value === item.value))]}
        value={selected}
        getOptionLabel={option => option.label}
        getOptionKey={option => option.value}
        isOptionEqualToValue={(option, value) => option.value === value.value}
        onChange={(_, next) => onChange(next.map(option => option.value))}
        renderInput={params => <TextField {...params} label={label} name="values" />}
      />}
    </ResponsiveAutocompleteTags>
  );
}

function emptyRow(id: number) {
  return { id, criterion: { field: "", operator: "", values: [] } };
}

function comparableCriteria(criteria: FilterCriterion[]) {
  return criteria.filter(criterion => criterion.field).map(({ field, operator, values }) => {
    const comparable = operator === "oneOf" ? [...values].sort() : values.map(value => value.trim());
    return JSON.stringify([field, operator, comparable]);
  }).sort().join("\n");
}

function draftRows(applied: FilterCriterion[]) {
  return [...applied.map((criterion, id) => ({ id, criterion })), emptyRow(applied.length)];
}

export function CriteriaFilterForm({ fields, applied, onApply, renderPanel, searchQuery, onReset, resetEnabled }: {
  fields: FilterField[];
  searchQuery?: string;
  onReset?: () => void;
  resetEnabled?: boolean;
  applied: FilterCriterion[];
  onApply: (criteria: FilterCriterion[]) => void;
  renderPanel: (criteria: ReactNode, actions: ReactNode) => ReactNode;
}) {
  const formId = useId();
  const appliedKey = JSON.stringify(applied);
  const [previousAppliedKey, setPreviousAppliedKey] = useState(appliedKey);
  const [draft, setDraft] = useState(() => draftRows(applied));
  const [error, setError] = useState("");
  if (appliedKey !== previousAppliedKey) {
    setPreviousAppliedKey(appliedKey);
    setDraft(draftRows(applied));
    setError("");
  }
  const configured = draft.slice(0, -1).map(row => row.criterion);
  const hasChanges = comparableCriteria(configured) !== comparableCriteria(applied);
  const errorRef = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  function update(id: number, change: Partial<FilterCriterion>) {
    setError("");
    setDraft(rows => rows.map(row => row.id === id ? { ...row, criterion: { ...row.criterion, ...change } } : row));
  }

  function selectField(id: number, selected: FilterField, isNew: boolean) {
    if (isNew && configured.length >= MAX_FILTER_CRITERIA) {
      setError(`Vous pouvez ajouter au maximum ${MAX_FILTER_CRITERIA} filtres.`);
      setDraft(rows => [...rows.slice(0, -1), emptyRow(id + 1)]);
      return;
    }
    const criterion = { field: selected.value, operator: operators[selected.kind][0][0], values: [] };
    if (isNew) {
      setError("");
      setDraft(rows => [...rows.slice(0, -1), { id, criterion }, emptyRow(id + 1)]);
    } else {
      update(id, criterion);
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!hasChanges) return;
    const criteria = configured.map(criterion => ({
      ...criterion,
      values: criterion.operator === "oneOf" ? criterion.values : criterion.values.map(value => value.trim()),
    }));
    for (const criterion of criteria) {
      const field = fields.find(item => item.value === criterion.field);
      if (!field) {
        setError("Choisissez un champ pour chaque filtre.");
        return;
      }
      if (criterion.operator === "present" || criterion.operator === "missing") continue;
      const [first, last] = criterion.values;
      const ordered = field?.kind === "number" ? Number(first) <= Number(last) : first <= last;
      if (!first || criterion.values.some(value => !value.trim()) || (criterion.operator === "between" && (!last || !ordered))) {
        setError(`Vérifiez les valeurs du filtre « ${field.label} ».`);
        return;
      }
    }
    const normalized = criteria.map(criterion => fields.find(field => field.value === criterion.field)?.kind === "number"
      ? { ...criterion, values: criterion.values.map(value => String(Number(value))) }
      : criterion);
    const sizeError = filterSizeError(normalized, searchQuery);
    if (sizeError) {
      setError(sizeError);
      return;
    }
    setError("");
    onApply(normalized);
  }

  return renderPanel(
    <form id={formId} aria-label="Filtres avancés" onSubmit={submit} className="grid w-full min-w-0 gap-3">
      <div className="grid min-w-0 gap-2 overflow-x-auto px-0.5 py-2" role="region" aria-label="Critères de filtrage" tabIndex={0}>
        {draft.map(({ id, criterion }) => {
          const field = fields.find(item => item.value === criterion.field);
          const available = !field ? [] : field.optional
            ? [...operators[field.kind], ["present", "Renseigné"], ["missing", "Non renseigné"]]
            : operators[field.kind];
          const presence = criterion.operator === "present" || criterion.operator === "missing";
          const fitTags = field?.kind === "choice" || field?.kind === "custom";
          const setValues = (values: string[]) => update(id, { values });
          return (
            <div key={id} role="group" aria-label={field?.label ?? "Nouveau filtre"}
              className={`flex items-center gap-2 ${fitTags ? "min-w-0" : "min-w-max sm:min-w-0"}`}>
              <IconButton type="button" size="small" disabled={!field} aria-hidden={!field}
                aria-label={field ? `Retirer le filtre ${field.label}` : undefined}
                className="shrink-0 pointer-coarse:min-h-11 pointer-coarse:min-w-11"
                onClick={() => { setError(""); setDraft(rows => rows.filter(row => row.id !== id)); }}>
                <Plus size={16} aria-hidden="true"
                  className={`motion-safe:transition-transform motion-safe:duration-150 ${field ? "rotate-45" : ""}`} />
              </IconButton>
              <Autocomplete<FilterField, false, boolean, false>
                disableClearable={Boolean(field)}
                className="w-36 shrink-0 sm:w-44"
                options={fields}
                value={field ?? null}
                getOptionLabel={item => item.label}
                getOptionKey={item => item.value}
                isOptionEqualToValue={(item, selected) => item.value === selected.value}
                onChange={(_, selected) => {
                  if (selected) selectField(id, selected, !criterion.field);
                }}
                renderInput={params => <TextField {...params} label="Champ" name="field"
                  placeholder="Choisir un champ" />}
              />
              {field?.kind === "text" && available.length === 1 && (
                <TextField label="Opérateur" name="operator" value={available[0][1]}
                  className="w-29 shrink-0 sm:w-36" slotProps={{ input: { readOnly: true } }} />
              )}
              {available.length > 1 && (
                <TextField select label="Opérateur" name="operator" value={criterion.operator}
                  className="w-29 shrink-0 sm:w-36"
                  onChange={event => update(id, { operator: event.target.value, values: [] })}>
                  {available.map(([value, label]) => <MenuItem key={value} value={value}>{label}</MenuItem>)}
                </TextField>
              )}
              {field && !presence && <div className="flex min-w-32 grow items-center gap-2 [&>.MuiAutocomplete-root]:min-w-0 [&>.MuiAutocomplete-root]:flex-1 [&_.MuiAutocomplete-inputRoot]:flex-nowrap [&_.MuiAutocomplete-tag]:min-w-0">
                {field.kind === "custom" ? field.control(criterion.values, setValues)
                : field.kind === "choice" ? <FilterChoices options={field.options} values={criterion.values} onChange={setValues} label={field.label} />
                : Array.from({ length: criterion.operator === "between" ? 2 : 1 }, (_, index) => (
                  <TextField
                    key={index}
                    label={criterion.operator === "between" ? (index === 0 ? "Début" : "Fin") : "Valeur"}
                    name={`value-${index}`}
                    className={field.kind === "date" ? "min-w-30 flex-1" : "min-w-20 flex-1"}
                    type={field.kind === "text" ? "text" : field.kind}
                    required
                    value={criterion.values[index] ?? ""}
                    slotProps={{
                      inputLabel: field.kind === "date" ? { shrink: true } : undefined,
                      htmlInput: field.kind === "number" ? { min: 0, max: 2147483647, step: 1 } : undefined,
                    }}
                    onChange={event => {
                      const values = Array.from({ length: criterion.operator === "between" ? 2 : 1 },
                        (_, position) => position === index ? event.target.value : criterion.values[position] ?? "");
                      setValues(values);
                    }}
                  />
                ))}
              </div>}
            </div>
          );
        })}
      </div>
      <p role="alert" ref={errorRef} tabIndex={-1} hidden={!error} className="text-sm">{error}</p>
    </form>,
    <>
      {hasChanges && <Button type="submit" form={formId} size="small" variant="contained">Appliquer les filtres</Button>}
      {configured.length > 0 && <Button type="button" size="small"
        onClick={() => { setError(""); setDraft(rows => rows.slice(-1)); }}>Effacer les filtres</Button>}
      {resetEnabled && onReset && <Button type="button" size="small"
        onClick={() => {
          setError("");
          setDraft(rows => rows.slice(-1));
          onReset();
        }}>Réinitialiser</Button>}
    </>,
  );
}
