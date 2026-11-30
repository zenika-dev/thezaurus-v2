"use client";

import { useId, useState, type ReactNode } from "react";
import Button from "@mui/material/Button";
import { ChevronDown, ChevronUp, Funnel } from "lucide-react";

export function FilterPanel({ quickFilter, activeCount, total, children, framed = true, actions, expanded: controlledExpanded, onExpandedChange }: {
  quickFilter?: ReactNode;
  activeCount: number;
  total: number;
  children: ReactNode;
  framed?: boolean;
  actions?: ReactNode;
  expanded?: boolean;
  onExpandedChange?: (expanded: boolean) => void;
}) {
  const [localExpanded, setLocalExpanded] = useState(false);
  const expanded = controlledExpanded ?? localExpanded;
  const panelId = useId();

  return (
    <div className="min-w-0 flex-1">
      <div className="flex flex-wrap items-center gap-3">
        {quickFilter}
        <Button
          type="button"
          size="small"
          variant="outlined"
          startIcon={<Funnel size={14} />}
          endIcon={expanded ? <ChevronUp size={14} /> : <ChevronDown size={14} />}
          aria-expanded={expanded}
          aria-controls={panelId}
          onClick={() => (onExpandedChange ?? setLocalExpanded)(!expanded)}
        >
          Filtres{activeCount > 0 ? ` (${activeCount})` : ""}
        </Button>
        {expanded && actions}
        <p role="status" className="ml-auto text-sm text-text-muted">
          {total} résultat{total !== 1 ? "s" : ""}
        </p>
      </div>
      <div id={panelId} hidden={!expanded}>
        <div className={framed ? "mt-4 flex flex-wrap items-center gap-4 rounded-2xl border border-border bg-surface-muted p-4" : "mt-3"}>
          {children}
        </div>
      </div>
    </div>
  );
}
