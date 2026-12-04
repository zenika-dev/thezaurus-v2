"use client";

import { Divider, IconButton, Tooltip } from "@mui/material";
import {
  Bold,
  Code,
  FileCode,
  Italic,
  Link as LinkIcon,
  List,
  ListOrdered,
  Quote,
  Strikethrough,
} from "lucide-react";

export function MarkdownFormattingControls({ disabled, slack = false, applyWrap, applyLinePrefix }: {
  disabled: boolean;
  slack?: boolean;
  applyWrap: (prefix: string, suffix: string, placeholder: string) => void;
  applyLinePrefix: (prefix: string, placeholder?: string) => void;
}) {
  const bold = slack ? "*" : "**";
  const strike = slack ? "~" : "~~";
  const bullet = slack ? "• " : "- ";

  return <>
    <Tooltip title={"Gras (" + bold + "texte" + bold + ")"}>
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyWrap(bold, bold, "texte en gras")} aria-label="Gras">
          <Bold size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Tooltip title="Italique (_texte_)">
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyWrap("_", "_", "texte en italique")} aria-label="Italique">
          <Italic size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Tooltip title={"Barré (" + strike + "texte" + strike + ")"}>
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyWrap(strike, strike, "texte barré")} aria-label="Barré">
          <Strikethrough size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Divider orientation="vertical" flexItem className="mx-1" />
    <Tooltip title="Code en ligne (`code`)">
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyWrap("`", "`", "code")} aria-label="Code">
          <Code size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Tooltip title="Bloc de code (```)">
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyWrap("```\n", "\n```", "bloc de code")} aria-label="Bloc de code">
          <FileCode size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Tooltip title="Citation (> citation)">
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyLinePrefix("> ", "citation")} aria-label="Citation">
          <Quote size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Divider orientation="vertical" flexItem className="mx-1" />
    <Tooltip title={"Liste à puces (" + bullet + "élément)"}>
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyLinePrefix(bullet, "élément")} aria-label="Liste à puces">
          <List size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Tooltip title="Liste numérotée (1. élément)">
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => applyLinePrefix("1. ", "élément")} aria-label="Liste numérotée">
          <ListOrdered size={16} />
        </IconButton>
      </span>
    </Tooltip>
    <Tooltip title={slack ? "Lien (<url|texte>)" : "Lien ([texte](url))"}>
      <span>
        <IconButton type="button" size="small" disabled={disabled} onClick={() => slack ? applyWrap("<https://|", ">", "Libellé du lien") : applyWrap("[", "](https://)", "Libellé du lien")} aria-label="Insérer un lien">
          <LinkIcon size={16} />
        </IconButton>
      </span>
    </Tooltip>
  </>;
}
