"use client";

import { useId, useRef, useState } from "react";
import { Alert, Button, IconButton, Snackbar, TextField, Tooltip } from "@mui/material";
import { Copy, Eye, Heading2, Heading3, Pencil } from "lucide-react";
import Markdown from "react-markdown";
import remarkBreaks from "remark-breaks";
import remarkGfm from "remark-gfm";
import { MarkdownFormattingControls } from "@/shared/ui/MarkdownFormattingControls";

export function TalkAbstractContent({ source }: { source: string }) {
  return (
    <div className="min-w-0 overflow-x-auto text-sm text-text wrap-break-word
      [&_a]:text-link [&_a]:underline [&_blockquote]:border-s-2 [&_blockquote]:border-border
      [&_blockquote]:ps-3 [&_code]:bg-surface-muted [&_h1]:text-lg [&_h2]:text-base
      [&_:is(h1,h2,h3,h4,h5,h6)]:font-semibold [&_ol]:list-decimal [&_ul]:list-disc
      [&_:is(ol,ul)]:ps-6 [&_pre]:overflow-x-auto [&_pre]:rounded [&_pre]:bg-surface-muted
      [&_pre]:p-2 [&>*+*]:mt-2">
      <Markdown remarkPlugins={[remarkGfm, remarkBreaks]} disallowedElements={["img"]}>
        {source}
      </Markdown>
    </div>
  );
}

export function CopyTalkAbstractButton({ source }: { source: string }) {
  const [feedback, setFeedback] = useState<"success" | "error" | null>(null);

  async function copyAbstract() {
    try {
      await navigator.clipboard.writeText(source);
      setFeedback("success");
    } catch {
      setFeedback("error");
    }
  }

  return <>
    <Tooltip title="Copier l’abstract Markdown">
      <IconButton type="button" size="small" color="primary" aria-label="Copier l’abstract Markdown" onClick={copyAbstract}>
        <Copy size={16} aria-hidden="true" />
      </IconButton>
    </Tooltip>
    <Snackbar open={feedback !== null} autoHideDuration={4000} onClose={() => setFeedback(null)}>
      <Alert severity={feedback ?? "success"} onClose={() => setFeedback(null)}>
        {feedback === "error" ? "Impossible de copier l’abstract" : "Abstract copié"}
      </Alert>
    </Snackbar>
  </>;
}

export function TalkAbstractEditor({ source, onChange, disabled, error, initialPreview = false }: {
  source: string;
  onChange: (value: string) => void;
  disabled: boolean;
  error?: string;
  initialPreview?: boolean;
}) {
  const id = useId();
  const [preview, setPreview] = useState(initialPreview);
  const inputRef = useRef<HTMLTextAreaElement>(null);

  function replaceSelection(start: number, end: number, prefix: string, text: string, suffix = "") {
    const input = inputRef.current;
    if (!input) return;

    onChange(source.slice(0, start) + prefix + text + suffix + source.slice(end));
    requestAnimationFrame(() => {
      if (inputRef.current !== input) return;
      input.focus();
      input.setSelectionRange(start + prefix.length, start + prefix.length + text.length);
    });
  }

  function applyWrap(prefix: string, suffix: string, placeholder: string) {
    const input = inputRef.current;
    if (!input) return;

    const { selectionStart, selectionEnd } = input;
    if (prefix.startsWith("```")) {
      if (selectionStart > 0 && source[selectionStart - 1] !== "\n") prefix = "\n" + prefix;
      if (selectionEnd < source.length && source[selectionEnd] !== "\n") suffix += "\n";
    }
    replaceSelection(selectionStart, selectionEnd, prefix,
      source.slice(selectionStart, selectionEnd) || placeholder, suffix);
  }

  function applyLinePrefix(prefix: string, placeholder = "élément") {
    const input = inputRef.current;
    if (!input) return;

    const { selectionStart, selectionEnd } = input;
    const start = source.slice(0, selectionStart).lastIndexOf("\n") + 1;
    const nextBreak = source.indexOf("\n", Math.max(selectionStart, selectionEnd - 1));
    const end = nextBreak === -1 ? source.length : nextBreak;
    const lines = (source.slice(start, end) || placeholder).replaceAll("\n", "\n" + prefix);
    replaceSelection(start, end, prefix, lines);
  }

  return (
    <div className="min-w-0">
      <label htmlFor={id + "-source"} className="mb-1.5 block text-sm font-medium text-text">
        Abstract / Description <span aria-hidden="true">*</span>
      </label>
      <div className="min-w-0 rounded-lg border border-border">
        <div className="flex flex-wrap items-center justify-between gap-1 border-b border-border bg-surface-muted/40 p-1.5">
          {!preview && <div role="group" aria-label="Mise en forme de l’abstract" className="flex flex-wrap items-center gap-1">
            <Tooltip title="Titre de niveau 2">
              <span><IconButton type="button" size="small" disabled={disabled}
                aria-label="Titre de niveau 2" onClick={() => applyLinePrefix("## ", "Titre")}>
                <Heading2 size={16} aria-hidden="true" />
              </IconButton></span>
            </Tooltip>
            <Tooltip title="Titre de niveau 3">
              <span><IconButton type="button" size="small" disabled={disabled}
                aria-label="Titre de niveau 3" onClick={() => applyLinePrefix("### ", "Titre")}>
                <Heading3 size={16} aria-hidden="true" />
              </IconButton></span>
            </Tooltip>
            <MarkdownFormattingControls disabled={disabled} applyWrap={applyWrap} applyLinePrefix={applyLinePrefix} />
          </div>}
          <div className="ms-auto flex items-center gap-1">
            <Button type="button" size="small" onClick={() => setPreview(!preview)}
              startIcon={preview ? <Pencil size={14} aria-hidden="true" /> : <Eye size={14} aria-hidden="true" />}
              sx={{ minWidth: 0, px: 1 }}>
              {preview ? "Écrire" : "Aperçu"}
            </Button>
            <CopyTalkAbstractButton source={source} />
          </div>
        </div>
        <div hidden={preview} className="p-2">
          <TextField id={id + "-source"} value={source}
            onChange={event => onChange(event.target.value)} inputRef={inputRef}
            multiline rows={4} fullWidth required disabled={disabled}
            placeholder="Décrivez le contenu de votre talk..." error={!!error} helperText={error} />
        </div>
        <div role="region" aria-label="Aperçu de l’abstract" hidden={!preview}
          tabIndex={preview ? 0 : undefined} className="min-h-28 p-3">
          {preview && (source.trim()
            ? <TalkAbstractContent source={source} />
            : <p className="text-sm text-text-muted">Aucun texte à prévisualiser.</p>)}
          {preview && error && <p className="mt-2 text-sm text-error">{error}</p>}
        </div>
      </div>
    </div>
  );
}
