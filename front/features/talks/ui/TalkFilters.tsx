"use client";

import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { conferenceApi, formatConferenceDate } from "@/entities/conference";
import { SpeakerAutocomplete, talkApi, agencyLabels, languageLabels, talkStatusConfig, visibilityLabels } from "@/entities/talk";
import { useTalkFormats } from "@/entities/talk-format";
import { normalizeText } from "@/entities/user";
import { legacyFormatLabels } from "@/entities/talk/model";
import { queryKeys } from "@/shared/api";
import { type FilterCriterion } from "@/shared/api/filter-criteria";
import { CriteriaFilterForm, FilterChoices, type FilterField } from "@/shared/ui/CriteriaFilterForm";
import { FilterPanel } from "@/shared/ui/FilterPanel";
import { FilterChip } from "@/shared/ui/FilterChip";
import { SearchField } from "@/shared/ui/SearchField";

function choices(labels: Record<string, string>) {
  return Object.entries(labels).map(([value, label]) => ({ value, label }));
}

function ConferenceChoices({ values, onChange }: { values: string[]; onChange: (values: string[]) => void }) {
  const { data = [], isError } = useQuery({
    queryKey: queryKeys.conferences.lists(),
    queryFn: conferenceApi.getConferences,
  });
  const { data: filterOptions, isError: optionsError } = useTalkFilterOptions();
  const options = [
    ...data.map(conference => ({
      value: /^(name|id):/.test(conference.id) ? `id:${conference.id}` : conference.id,
      label: [conference.name, conference.date && formatConferenceDate(conference.date)].filter(Boolean).join(" — "),
    })),
    ...(filterOptions?.conferenceNames ?? []).map(name => ({
      value: `name:${name}`,
      label: `${name} (saisie libre)`,
    })),
  ];
  return <>
    <FilterChoices
      label="Conférence"
      options={options}
      values={values}
      onChange={onChange}
    />
    {(isError || optionsError) && <p role="alert">Impossible de charger les conférences.</p>}
  </>;
}

function useTalkFilterOptions() {
  return useQuery({
    queryKey: queryKeys.talks.filterOptions(),
    queryFn: talkApi.getFilterOptions,
    staleTime: 60_000,
  });
}

function StoredChoices({ values, onChange, label, optionKey, labels }: {
  values: string[];
  onChange: (values: string[]) => void;
  label: string;
  optionKey: "offices" | "formats" | "languages";
  labels: Record<string, string>;
}) {
  const { data, isError } = useTalkFilterOptions();
  const options = { ...labels };
  for (const value of data?.[optionKey] ?? []) {
    if (!Object.hasOwn(options, value)) options[value] = value;
  }
  return <>
    <FilterChoices label={label} options={choices(options)} values={values} onChange={onChange} />
    {isError && <p role="alert">Impossible de charger les valeurs enregistrées.</p>}
  </>;
}

function FormatChoices({ values, onChange }: { values: string[]; onChange: (values: string[]) => void }) {
  const { data = [] } = useTalkFormats();
  const labels = {
    ...legacyFormatLabels,
    ...Object.fromEntries(data.map(format => [format.id, format.label])),
  };
  return <StoredChoices label="Format" optionKey="formats" labels={labels} values={values} onChange={onChange} />;
}

function speakerKey(speaker: { email?: string | null; name: string }) {
  const email = speaker.email?.trim();
  return email ? `email:${email.toLowerCase()}` : `name:${normalizeText(speaker.name.trim())}`;
}

function SpeakerChoices({ values, onChange }: { values: string[]; onChange: (values: string[]) => void }) {
  const { data, isError } = useTalkFilterOptions();
  return <>
    <SpeakerAutocomplete
      label="Speakers"
      responsiveTags
      contributorKey={speakerKey}
      suggestionLimit={50}
      suggestions={(data?.speakers ?? []).flatMap(speaker => speaker.name
        ? [{ name: speaker.name, email: speaker.email ?? "" }]
        : [])}
      isSameContributor={(first, second) => speakerKey(first) === speakerKey(second)}
      value={values.map(value => value.startsWith("email:")
        ? { name: data?.speakers?.find(item => item.email?.toLowerCase() === value.slice(6).toLowerCase())?.name ?? value.slice(6),
            email: value.slice(6) }
        : { name: value.slice(5), email: "" })}
      onChange={speakers => onChange(speakers.map(speaker => speaker.email
        ? `email:${speaker.email}`
        : `name:${speaker.name}`))}
    />
    {isError && <p role="alert">Impossible de charger les speakers enregistrés.</p>}
  </>;
}

const fields: FilterField[] = [
  { value: "title", label: "Titre", kind: "text" },
  { value: "description", label: "Résumé", kind: "text" },
  {
    value: "speakers", label: "Speakers", kind: "custom",
    control: (values, onChange) => <SpeakerChoices values={values} onChange={onChange} />,
  },
  { value: "office", label: "Agence", kind: "custom",
    control: (values, onChange) => <StoredChoices label="Agence" optionKey="offices" labels={agencyLabels} values={values} onChange={onChange} /> },
  { value: "conference", label: "Conférence", kind: "custom", optional: true,
    control: (values, onChange) => <ConferenceChoices values={values} onChange={onChange} /> },
  { value: "status", label: "Statut", kind: "choice",
    options: Object.entries(talkStatusConfig).map(([value, { label }]) => ({ value, label })) },
  { value: "conferenceStatus", label: "Statut de candidature", kind: "choice",
    options: choices({ SUBMITTED: "Soumis", ACCEPTED: "Accepté", REJECTED: "Refusé" }) },
  { value: "visibility", label: "Visibilité", kind: "choice", options: choices(visibilityLabels) },
  { value: "format", label: "Format", kind: "custom",
    control: (values, onChange) => <FormatChoices values={values} onChange={onChange} /> },
  { value: "date", label: "Date", kind: "date", optional: true },
  { value: "language", label: "Langue", kind: "custom", optional: true,
    control: (values, onChange) => <StoredChoices label="Langue" optionKey="languages" labels={languageLabels} values={values} onChange={onChange} /> },
  { value: "notes", label: "Notes", kind: "text", optional: true },
  { value: "slides", label: "Slides", kind: "text", optional: true },
  { value: "replay", label: "Replay", kind: "text", optional: true },
  { value: "audience", label: "Audience", kind: "number", optional: true },
];

export function TalkFilters({ query, setQuery, filters, filterErrors = [], office, status, applyFilters, resetFilters, personal, setPersonal, total }: {
  query: string;
  setQuery: (query: string) => string | undefined;
  filters: FilterCriterion[];
  filterErrors?: string[];
  office: string;
  status: string;
  applyFilters: (criteria: FilterCriterion[]) => string | undefined;
  resetFilters: () => void;
  personal: boolean;
  setPersonal: (enabled: boolean) => void;
  total: number;
}) {
  const [expanded, setExpanded] = useState(false);
  const [hasOpened, setHasOpened] = useState(false);
  const [searchError, setSearchError] = useState<string>();
  const applied = [
    ...filters,
    ...(status === "All" ? [] : [{ field: "status", operator: "oneOf", values: [status] }]),
    ...(office ? [{ field: "office", operator: "oneOf", values: [office] }] : []),
  ];
  return (
    <div className="grid gap-3">
      {(searchError || filterErrors.length > 0) && (
        <div role="alert" className="text-sm text-destructive">
          {searchError && <p>{searchError}</p>}
          {filterErrors.map(error => <p key={error}>{error}</p>)}
        </div>
      )}
      <CriteriaFilterForm fields={fields} applied={applied}
        onApply={criteria => setSearchError(applyFilters(criteria))}
        onReset={() => { setSearchError(undefined); resetFilters(); }}
        resetEnabled={Boolean(applied.length || query || personal || filterErrors.length)}
        renderPanel={(criteria, actions) => (
          <FilterPanel framed={false} activeCount={applied.length + Number(Boolean(query))} total={total} actions={actions}
            expanded={expanded} onExpandedChange={open => { setExpanded(open); if (open) setHasOpened(true); }}
            quickFilter={<FilterChip active={personal} onClick={() => setPersonal(!personal)} label="Mes talks" />}>
            <div className="grid min-w-0 gap-3">
              <SearchField query={query} onSearch={value => setSearchError(setQuery(value))} label="Rechercher" hint="Titre, résumé, nom ou e-mail du speaker, conférence" />
              {hasOpened && criteria}
            </div>
          </FilterPanel>
        )} />
    </div>
  );
}
