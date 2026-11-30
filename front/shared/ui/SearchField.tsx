"use client";

import { useEffect, useRef } from "react";
import Button from "@mui/material/Button";
import TextField from "@mui/material/TextField";

export function SearchField({ query, onSearch, label, hint }: {
  query: string;
  onSearch: (query: string) => void;
  label: string;
  hint: string;
}) {
  const inputRef = useRef<HTMLInputElement>(null);
  useEffect(() => {
    const input = inputRef.current;
    if (input && input.value !== query) input.value = query;
  }, [query]);

  return (
    <form
      role="search"
      aria-label={label}
      className="flex w-full flex-wrap items-start gap-2"
      onSubmit={(event) => {
        event.preventDefault();
        onSearch(String(new FormData(event.currentTarget).get("q") ?? "").trim());
      }}
    >
      <TextField
        inputRef={inputRef}
        name="q"
        type="search"
        label={label}
        defaultValue={query}
        helperText={hint}
        size="small"
        className="min-w-0 basis-64 grow"
        slotProps={{ htmlInput: { maxLength: 200 } }}
      />
      <Button type="submit" variant="outlined">Rechercher</Button>
    </form>
  );
}
