"use client";

import { useState } from "react";
import { Alert, Autocomplete, Button, TextField } from "@mui/material";
import { useQueryClient } from "@tanstack/react-query";
import { FormDialog } from "@/shared/ui";
import { queryKeys } from "@/shared/api";
import { type ConferenceData } from "@/entities/conference";
import { type TalkFormat, formatQueryKey, formatRequest, useTalkFormats } from "@/entities/talk-format";

export function ConferenceFormatsEditor({ conference }: { conference: ConferenceData }) {
  const client = useQueryClient();
  const { data: formats, isError } = useTalkFormats();
  const initial = conference.acceptedFormatIds ?? [];
  const [selectedIds, setSelectedIds] = useState(initial);
  const [savedIds, setSavedIds] = useState(initial);
  const [newLabel, setNewLabel] = useState<string>();
  const [confirm, setConfirm] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");

  const selected = formats?.filter(format => selectedIds.includes(format.id)) ?? [];
  const options = formats?.filter(format => !format.archived || selectedIds.includes(format.id)) ?? [];
  const changed = selectedIds.length !== savedIds.length || selectedIds.some(id => !savedIds.includes(id));

  function addDefaults() {
    const defaults = formats?.filter(format => !format.archived && format.scope === "DEFAULT") ?? [];
    setSelectedIds(ids => [...new Set([...ids, ...defaults.map(format => format.id)])]);
  }

  async function save(label?: string) {
    if (saving) return;
    setSaving(true);
    setError("");
    try {
      const updated = await formatRequest<ConferenceData>(
        `/conferences/${encodeURIComponent(conference.id)}/talk-formats`, "PUT",
        { formatIds: selectedIds, newReservedLabel: label },
      );
      const ids = updated.acceptedFormatIds ?? [];
      setSelectedIds(ids);
      setSavedIds(ids);
      setNewLabel(undefined);
      setConfirm(false);
      await Promise.all([
        client.invalidateQueries({ queryKey: formatQueryKey }),
        client.invalidateQueries({ queryKey: queryKeys.conferences.all }),
      ]);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Enregistrement impossible.");
    } finally {
      setSaving(false);
    }
  }

  function saveSelection() {
    if (!savedIds.length && selected.some(format => format.scope === "CONFERENCE_ONLY")) setConfirm(true);
    else void save();
  }

  function createReserved() {
    if (!newLabel?.trim()) return;
    if (!savedIds.length) setConfirm(true);
    else void save(newLabel);
  }

  return <section className="flex flex-col gap-3 border-t border-divider pt-4">
    <h3 className="text-base font-semibold">Formats de talk acceptés</h3>
    {isError && <Alert severity="error">Impossible de charger les formats.</Alert>}
    <Autocomplete<TalkFormat, true> multiple options={options} value={selected}
      disabled={!formats || saving} getOptionKey={option => option.id}
      isOptionEqualToValue={(option, value) => option.id === value.id}
      getOptionLabel={format => format.archived ? `${format.label} (archivé)` : format.label}
      onChange={(_, items) => setSelectedIds(items.map(item => item.id))}
      renderInput={params => <TextField {...params} label="Formats acceptés" />} />
    {!selectedIds.length && <Alert severity="info">
      {savedIds.length
        ? "Après enregistrement, la conférence acceptera de nouveau tous les formats disponibles par défaut."
        : "Cette conférence accepte tous les formats disponibles par défaut."}
    </Alert>}
    <div className="flex flex-wrap gap-2">
      <Button disabled={!formats || saving} onClick={addDefaults}>Ajouter les formats par défaut</Button>
      <Button disabled={!formats || saving} onClick={() => { setError(""); setNewLabel(""); }}>Créer un format réservé</Button>
      <Button variant="contained" disabled={!changed || saving} onClick={saveSelection}>Enregistrer les formats</Button>
    </div>
    {error && newLabel === undefined && !confirm && <Alert severity="error">{error}</Alert>}
    {(newLabel !== undefined || confirm) && <FormDialog open onClose={() => {
      if (!saving) { setNewLabel(undefined); setConfirm(false); setError(""); }
    }} title={confirm ? "Passer à une liste personnalisée" : "Créer un format réservé"}
      submitLabel={confirm ? (newLabel !== undefined ? "Créer et appliquer la liste" : "Appliquer la liste") : "Créer"}
      disableSubmit={newLabel !== undefined && !newLabel.trim()}
      onSubmit={confirm ? () => void save(newLabel) : createReserved} isSubmitting={saving}>
      <div className="flex flex-col gap-3 pt-2">
        {confirm && <>
          <p>La conférence acceptera uniquement les formats de cette liste.
            Les futurs formats par défaut devront être ajoutés manuellement.</p>
          <Button disabled={saving} onClick={addDefaults}>Ajouter les formats par défaut</Button>
          {selected.length > 0 && <p>{selected.map(format => format.label).join(", ")}</p>}
        </>}
        {newLabel !== undefined
          ? <TextField autoFocus required label="Libellé" value={newLabel} disabled={saving}
            slotProps={{ htmlInput: { maxLength: 75 } }} error={Boolean(error)} helperText={error}
            onChange={event => { setError(""); setNewLabel(event.target.value); }} />
          : error && <Alert severity="error">{error}</Alert>}
      </div>
    </FormDialog>}
  </section>;
}
