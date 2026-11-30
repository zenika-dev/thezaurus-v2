"use client";

import { useState } from "react";
import { Funnel } from "lucide-react";
import Button from "@mui/material/Button";
import TextField from "@mui/material/TextField";
import MenuItem from "@mui/material/MenuItem";
import { agencyLabels } from "@/shared/lib/offices";
import { SearchField } from "./SearchField";
import { FilterChip } from "./FilterChip";
import { FilterPanel } from "./FilterPanel";

interface ContributionFiltersProps<S extends string> {
  statuses: readonly S[];
  labels: Record<S, { label: string }>;
  status: S | "All";
  onStatusChange: (status: S | "All") => void;
  personalLabel: string;
  personalOnly: boolean;
  onPersonalChange: (enabled: boolean) => void;
  query: string;
  onSearch: (query: string) => void;
  searchHint: string;
  searchError?: string;
  office: string;
  onOfficeChange: (office: string) => void;
  total: number;
  onReset?: () => void;
}

export function ContributionFilters<S extends string>({
  query, onSearch, searchHint, searchError, office, onOfficeChange, total, statuses, labels, status, onStatusChange, personalLabel, personalOnly, onPersonalChange, onReset,
}: ContributionFiltersProps<S>) {
  const [searchReset, setSearchReset] = useState(0);

  return (
    <div className="grid gap-3">
      {searchError && <p role="alert" className="text-sm text-destructive">{searchError}</p>}
      <FilterPanel
        activeCount={Number(status !== "All") + Number(Boolean(query)) + Number(Boolean(office))}
        total={total}
        quickFilter={<FilterChip
          active={personalOnly}
          onClick={() => onPersonalChange(!personalOnly)}
          label={personalLabel}
        />}
      >
        <SearchField key={searchReset} query={query} onSearch={onSearch} label="Rechercher" hint={searchHint} />
        <TextField select size="small" label="Agence" value={office} onChange={(event) => onOfficeChange(event.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">Toutes les agences</MenuItem>
          {Object.entries(agencyLabels).map(([value, label]) => <MenuItem key={value} value={value}>{label}</MenuItem>)}
        </TextField>
        <div className="flex items-center gap-2 flex-wrap" role="group" aria-label="Statut">
          <Funnel size={14} className="text-text-muted shrink-0" />
          <span className="text-xs text-text-muted mr-2">Statut :</span>
          {(["All", ...statuses] as const).map((value) => (
            <FilterChip
              key={value}
              active={status === value}
              onClick={() => onStatusChange(value)}
              label={value === "All" ? "Tous" : labels[value].label}
            />
          ))}
        </div>
        {(status !== "All" || personalOnly || query || office || searchError) && (
          <Button
            type="button"
            onClick={() => {
              setSearchReset(count => count + 1);
              if (onReset) {
                onReset();
              } else {
                onStatusChange("All");
                onPersonalChange(false);
                onSearch("");
                onOfficeChange("");
              }
            }}
            variant="outlined" size="small"
          >
            Réinitialiser
          </Button>
        )}
      </FilterPanel>
    </div>
  );
}
