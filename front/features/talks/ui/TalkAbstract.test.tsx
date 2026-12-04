import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { CopyTalkAbstractButton, TalkAbstractContent, TalkAbstractEditor } from "./TalkAbstract";

afterEach(() => {
  cleanup();
  Reflect.deleteProperty(navigator, "clipboard");
});

it("previews the current abstract and copies its Markdown source in both modes", async () => {
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, "clipboard", { configurable: true, value: { writeText } });
  const source = "## Sujet\n\nUne **démo**\nsur deux lignes";
  const onChange = vi.fn();
  render(<TalkAbstractEditor source={source} onChange={onChange} disabled={false} />);

  expect(screen.getByRole("button", { name: "Aperçu" })).toBeTruthy();

  const copy = screen.getByRole("button", { name: "Copier l’abstract Markdown" });
  fireEvent.click(copy);
  expect(await screen.findByText("Abstract copié")).toBeTruthy();

  fireEvent.click(screen.getByRole("button", { name: "Aperçu" }));
  expect(screen.queryByRole("button", { name: "Titre de niveau 2" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Titre de niveau 3" })).toBeNull();
  const preview = screen.getByRole("region", { name: "Aperçu de l’abstract" });
  expect(within(preview).getByRole("heading", { name: "Sujet" })).toBeTruthy();
  expect(preview.querySelector("strong")?.textContent).toBe("démo");
  expect(preview.querySelector("br")).toBeTruthy();
  fireEvent.click(copy);
  expect(writeText.mock.calls).toEqual([[source], [source]]);

  fireEvent.click(screen.getByRole("button", { name: "Écrire" }));
  expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: /Abstract/ }).value).toBe(source);
  expect(onChange).not.toHaveBeenCalled();
});

it("copies the saved source from the read-only abstract", async () => {
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, "clipboard", { configurable: true, value: { writeText } });
  const source = "~~Brouillon~~ [Programme](https://example.com)";
  render(<><TalkAbstractContent source={source} /><CopyTalkAbstractButton source={source} /></>);

  expect(screen.getByRole("link", { name: "Programme" }).getAttribute("href")).toBe("https://example.com");
  fireEvent.click(screen.getByRole("button", { name: "Copier l’abstract Markdown" }));
  expect(await screen.findByText("Abstract copié")).toBeTruthy();
  expect(writeText).toHaveBeenCalledWith(source);
});

it("starts in preview when editing an existing abstract", () => {
  render(<TalkAbstractEditor source="**Démo**" onChange={vi.fn()} disabled={false} initialPreview />);

  expect(screen.getByRole("button", { name: "Écrire" })).toBeTruthy();
  expect(screen.getByRole("region", { name: "Aperçu de l’abstract" }).querySelector("strong")?.textContent).toBe("Démo");

  fireEvent.click(screen.getByRole("button", { name: "Écrire" }));
  expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: /Abstract/ }).value).toBe("**Démo**");
});
