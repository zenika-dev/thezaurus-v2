"use client";
import { CopyDetailLinkButton } from "@/shared/ui/CopyDetailLinkButton";

import { useUnsavedChanges } from "@/shared/lib/useUnsavedChanges";
import { useId, useState, type ReactNode } from "react";
import { Box, Button, CircularProgress,
  FormControl, FormHelperText, InputLabel, MenuItem, Select, TextField } from "@mui/material";
import { DatePicker } from "@mui/x-date-pickers/DatePicker";
import dayjs from "dayjs";
import { Bot } from "lucide-react";
import { FormDialog } from "@/shared/ui";
import { TalkStatus } from "@/shared/api";
import { type TalkData, SpeakerAutocomplete, agencyLabels, languageLabels,
  visibilityLabels, talkStatusConfig } from "@/entities/talk";
import { eligibleTalkFormats, useTalkFormats } from "@/entities/talk-format";
import { legacyFormatLabels } from "@/entities/talk/model";
import { ConferenceAutocomplete } from "@/entities/conference/ui/ConferenceAutocomplete";

interface TalkFormDialogProps {
  open: boolean;
  title: string;
  description: string;
  value: TalkData;
  onChange: <K extends keyof TalkData>(field: K, value: TalkData[K]) => void;
  onClose: () => void;
  onSubmit: () => void;
  onReview: () => void;
  submitLabel: string;
  disabled?: boolean;
  pending?: boolean;
  dirty?: boolean;
  assistantLoading: boolean;
  errors: Record<string, string | undefined>;
  feedback?: ReactNode;
  speakerWarning?: ReactNode;
  secondaryActions?: ReactNode | ((formatBlocked: boolean) => ReactNode);
  existingTalk?: boolean;
}

/** Même présentation pour la création, la modification et la consultation d’un talk. */
export function TalkFormDialog({ open, title, description, value, onChange, onClose, onSubmit,
  onReview, submitLabel, disabled = false, pending = false, dirty = false, assistantLoading, errors,
  feedback, speakerWarning, secondaryActions, existingTalk = false }: TalkFormDialogProps) {
  const requestClose = useUnsavedChanges(open && dirty, open && pending);
  const close = () => requestClose(onClose);
  const id = useId();
  const formId = `${id}-form`;
  const { data: formats, isError: formatLoadError } = useTalkFormats(open);
  const [clearedFormat, setClearedFormat] = useState(false);
  const availableFormats = eligibleTalkFormats(formats ?? [], value.conference?.acceptedFormatIds);
  const formatChoices = Object.fromEntries(availableFormats.map(format => [format.id, format.label]));
  const formatError = errors.format ?? (clearedFormat && !value.format
    ? "Le format précédent n’est pas accepté par cette conférence. Choisissez un autre format."
    : undefined);
  const formatBlocked = clearedFormat && !value.format;

  function changeConference(conference: TalkData["conference"]) {
    const previousConference = value.conference?.id ?? value.conference?.name;
    const nextConference = conference?.id ?? conference?.name;
    if (previousConference !== nextConference && value.format
        && !eligibleTalkFormats(formats ?? [], conference?.acceptedFormatIds).some(format => format.id === value.format)) {
      onChange("format", "");
      setClearedFormat(true);
    }
    onChange("conference", conference);
  }
  const renderSelectField = (field: "office" | "format" | "language" | "visibility", label: string,
    choices: Record<string, string>, required = false) => (
    <FormControl fullWidth required={required} disabled={disabled || (field === "format" && !formats)}
      error={Boolean(field === "format" ? formatError || formatLoadError : errors[field])}>
      <InputLabel id={`${id}-${field}-label`}>{label}</InputLabel>
      <Select value={value[field]} labelId={`${id}-${field}-label`} label={label}
        onChange={event => {
          if (field === "visibility") onChange(field, event.target.value === "PUBLIC" ? "PUBLIC" : "PRIVATE");
          else {
            if (field === "format") setClearedFormat(false);
            onChange(field, event.target.value);
          }
        }}>
        {value[field] && !choices[value[field]] && <MenuItem value={value[field]}>
          {formats?.find(format => format.id === value[field])?.label ?? legacyFormatLabels[value[field]] ?? value[field]} (valeur existante)
        </MenuItem>}
        {Object.entries(choices).map(([key, label]) => <MenuItem key={key} value={key}>{label}</MenuItem>)}
      </Select>
      {field === "format" && formatLoadError && <FormHelperText>Impossible de charger les formats.</FormHelperText>}
      {(field === "format" ? formatError : errors[field]) &&
        <FormHelperText>{field === "format" ? formatError : errors[field]}</FormHelperText>}
    </FormControl>
  );
  return (
    <FormDialog open={open} onClose={close} maxWidth="md" fullWidth
      titleId={`${id}-title`} title={title} showCloseButton={!pending} customActions
      actions={<>
        <Button variant="outlined" disabled={pending} onClick={close}>Annuler</Button>
        <div className="flex-1" />
        {existingTalk && <CopyDetailLinkButton path="/talks" parameter="talk" id={value.id} />}
        {typeof secondaryActions === "function" ? secondaryActions(formatBlocked) : secondaryActions}
        <Button variant="contained" disabled={disabled || formatBlocked} type="submit" form={formId}>{submitLabel}</Button>
      </>} headerAction={
        <Button variant="outlined" size="small" onClick={onReview} disabled={disabled || assistantLoading}
          startIcon={assistantLoading ? <CircularProgress size={16} className="text-link" />
            : <Bot size={18} className="text-link" />}
          className="normal-case">
          {assistantLoading ? "Traitement IA en cours..." : "Relire avec l’Assistant talk"}
        </Button>}>

        {feedback}
        <p className="text-sm text-text-muted mb-6">{description}</p>
        <Box component="form" id={formId} noValidate onSubmit={event => {
          event.preventDefault();
          if (!disabled && !formatBlocked) onSubmit();
        }} sx={{ display: "flex", flexDirection: "column", gap: 2 }}>
          <TextField label="Titre du talk" value={value.title} onChange={event => onChange("title", event.target.value)}
            required fullWidth disabled={disabled} placeholder="Ex: Building Resilient Microservices"
            error={!!errors.title} helperText={errors.title} />
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
            <SpeakerAutocomplete label="Speaker" required disabled={disabled}
              value={value.speakers.map(speaker => ({ name: speaker.name, email: speaker.email ?? "" }))}
              onChange={speakers => onChange("speakers", speakers)} error={!!errors.speakers} helperText={errors.speakers} />
            {renderSelectField("office", "Agence", agencyLabels, true)}
          </div>
          {speakerWarning}
          <TextField label="Abstract / Description" value={value.description} onChange={event => onChange("description", event.target.value)}
            multiline rows={4} fullWidth required disabled={disabled} placeholder="Décrivez le contenu de votre talk..."
            error={!!errors.description} helperText={errors.description} />
          <Box component="fieldset" sx={{ border: "none", p: 0, m: 0 }}>
            <Box component="legend" sx={{ display: "none" }}>Paramètres du talk</Box>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-4">
              {renderSelectField("format", "Format", formatChoices, true)}
              {renderSelectField("visibility", "Visibilité", visibilityLabels, true)}
              {renderSelectField("language", "Langue", languageLabels)}
            </div>
          </Box>
          <ConferenceAutocomplete value={value.conference} onChange={changeConference} disabled={disabled || !formats} />
          <DatePicker label="Date" value={value.date ? dayjs(value.date) : null} disabled={disabled}
            onChange={date => onChange("date", date ? date.format("YYYY-MM-DD") : "")}
            views={["year", "month", "day"]} format="DD/MM/YYYY"
            slotProps={{ textField: { fullWidth: true, error: !!errors.date || Boolean(value.date && !dayjs(value.date).isValid()), helperText: errors.date } }} />
          <TextField label="Notes / Commentaires" value={value.notes} onChange={event => onChange("notes", event.target.value)}
            multiline rows={4} fullWidth disabled={disabled} placeholder="Informations complémentaires..." />
          {existingTalk && <>
            <TextField select label="Statut" value={value.status} disabled={disabled} onChange={event => {
              const status = TalkStatus.find(status => status === event.target.value);
              if (status) onChange("status", status);
            }}>{TalkStatus.map(status => <MenuItem key={status} value={status}>{talkStatusConfig[status].label}</MenuItem>)}</TextField>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
              <TextField label="Slides" value={value.slides ?? ""} disabled={disabled} fullWidth
                onChange={event => onChange("slides", event.target.value)} error={!!errors.slides} helperText={errors.slides} />
              <TextField label="Replay" value={value.replay ?? ""} disabled={disabled} fullWidth
                onChange={event => onChange("replay", event.target.value)} error={!!errors.replay} helperText={errors.replay} />
            </div>
            <TextField label="Audience" type="number" value={value.audience ?? ""} disabled={disabled}
              onChange={event => onChange("audience", event.target.value === "" ? null : Number(event.target.value))}
              error={!!errors.audience} helperText={errors.audience} slotProps={{ htmlInput: { min: 0, step: 1 } }} />
          </>}
        </Box>
    </FormDialog>
  );
}
