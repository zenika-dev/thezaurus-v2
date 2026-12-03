"use client";

import { useId, useState } from "react";
import Link from "next/link";
import { Alert, Chip, MenuItem, Table, TableBody, TableCell, TableHead, TableRow, TextField } from "@mui/material";
import { Plus } from "lucide-react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import type { FilterCriterion } from "@/shared/api/filter-criteria";
import { CreateButton, FormDialog, PageHeader, Surface } from "@/shared/ui";
import {
  type FormatDraft, type FormatScope, type FormatUsage, type TalkFormat,
  formatQueryKey, formatRequest, formatScopes, formatUsageQueryKey,
} from "@/entities/talk-format";

function formatTalksHref(id: string) {
  const filters: FilterCriterion[] = [{ field: "format", operator: "oneOf", values: [id] }];
  return `/talks?${new URLSearchParams({ filters: JSON.stringify(filters) })}`;
}

export function TalkFormatsSection() {
  const client = useQueryClient();
  const { data = [], isPending, isError } = useQuery({
    queryKey: formatUsageQueryKey,
    queryFn: () => formatRequest<FormatUsage[]>("/talk-formats/usage"),
  });
  const [dialog, setDialog] = useState<{ id?: string; draft: FormatDraft }>();
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);
  const formId = useId();

  function open(format?: TalkFormat) {
    setError("");
    setDialog(format
      ? { id: format.id, draft: format }
      : { draft: { label: "", scope: "DEFAULT", archived: false } });
  }

  async function save() {
    if (!dialog || saving || !dialog.draft.label.trim()) return;
    setSaving(true);
    setError("");
    try {
      await formatRequest(
        dialog.id ? `/talk-formats/${encodeURIComponent(dialog.id)}` : "/talk-formats",
        dialog.id ? "PUT" : "POST",
        dialog.draft,
      );
      await client.invalidateQueries({ queryKey: formatQueryKey });
      setDialog(undefined);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Enregistrement impossible.");
    } finally {
      setSaving(false);
    }
  }

  const update = (patch: Partial<FormatDraft>) => {
    setError("");
    setDialog(current => current && { ...current, draft: { ...current.draft, ...patch } });
  };

  return <>
    <PageHeader title="Formats de talk" action={<CreateButton onClick={() => open()}>
      <Plus size={16} /> Ajouter un format
    </CreateButton>} />
    {isError && <Alert severity="error">Impossible de charger les formats de talk.</Alert>}
    <Surface className="overflow-x-auto">
      <Table aria-label="Formats de talk">
        <TableHead><TableRow>
          <TableCell>Libellé</TableCell><TableCell>Portée</TableCell><TableCell>État</TableCell>
          <TableCell>Talks</TableCell><TableCell>Actions</TableCell>
        </TableRow></TableHead>
        <TableBody>
          {isPending && <TableRow><TableCell colSpan={5}>Chargement des formats…</TableCell></TableRow>}
          {data.map(({ format, talkCount }) => <TableRow key={format.id}>
            <TableCell component="th" scope="row">{format.label}</TableCell>
            <TableCell>{formatScopes[format.scope]}</TableCell>
            <TableCell><Chip size="small" label={format.archived ? "Archivé" : "Actif"} /></TableCell>
            <TableCell><Link className="text-link hover:underline"
              aria-label={`${talkCount} talks au format ${format.label}`}
              href={formatTalksHref(format.id)}>
              {talkCount} talk{talkCount > 1 ? "s" : ""}
            </Link></TableCell>
            <TableCell><button type="button" className="text-link hover:underline"
              aria-label={`Modifier ${format.label}`} onClick={() => open(format)}>Modifier</button></TableCell>
          </TableRow>)}
        </TableBody>
      </Table>
    </Surface>
    {dialog && <FormDialog open onClose={() => !saving && setDialog(undefined)}
      title={dialog.id ? "Modifier le format" : "Ajouter un format"} formId={formId}
      submitLabel={dialog.id ? "Enregistrer" : "Créer"} disableSubmit={!dialog.draft.label.trim()}
      isSubmitting={saving} showCloseButton={!saving}>
      <form id={formId} className="flex flex-col gap-4 pt-2" onSubmit={event => {
        event.preventDefault();
        void save();
      }}>
        <TextField autoFocus required label="Libellé" placeholder="Université (180 minutes)"
          value={dialog.draft.label} disabled={saving} error={Boolean(error)} helperText={error}
          slotProps={{ htmlInput: { maxLength: 75 } }}
          onChange={event => update({ label: event.target.value })} />
        <TextField select label="Portée" value={dialog.draft.scope} disabled={saving}
          onChange={event => update({ scope: event.target.value as FormatScope })}>
          {Object.entries(formatScopes).map(([key, label]) => <MenuItem key={key} value={key}>{label}</MenuItem>)}
        </TextField>
        {dialog.id && <TextField select label="État" value={dialog.draft.archived ? "archived" : "active"}
          disabled={saving} onChange={event => update({ archived: event.target.value === "archived" })}>
          <MenuItem value="active">Actif</MenuItem><MenuItem value="archived">Archivé</MenuItem>
        </TextField>}
      </form>
    </FormDialog>}
  </>;
}
