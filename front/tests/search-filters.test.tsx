import { useState } from "react";
import { fitAutocompleteTags } from "@/shared/ui/ResponsiveAutocompleteTags";
import { SearchField } from "@/shared/ui/SearchField";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, renderHook, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { TalkFilters } from "@/features/talks/ui/TalkFilters";
import { CriteriaFilterForm } from "@/shared/ui/CriteriaFilterForm";
import { ContributionFilters } from "@/shared/ui/ContributionFilters";
import { afterEach, describe, expect, it, vi } from "vitest";
import { talkApi } from "@/entities/talk/api";
import { postApi } from "@/entities/post/api";
import { usePaginationUrlParams } from "@/shared/lib/usePaginationUrlParams";
import { parsePaginationSearchParams } from "@/shared/lib/pagination-params";
import { setMockSearchParams } from "./setup";

const statuses = ["DRAFT", "DONE"] as const;

afterEach(() => vi.unstubAllGlobals());

describe("Recherche et pagination", () => {
  it.each([
    { query: "Java", personal: false, panel: "Filtres (1)" },
    { query: "", personal: true, panel: "Filtres" },
  ])("propose la remise à zéro avec $panel et personal=$personal", async ({ query, personal, panel }) => {
    const reset = vi.fn();
    render(<TalkFilters query={query} setQuery={vi.fn()} resetFilters={reset}
      office="" status="All" filters={[]} applyFilters={vi.fn()} personal={personal}
      setPersonal={vi.fn()} total={3} />);
    expect(screen.queryByRole("searchbox")).not.toBeInTheDocument();
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: panel }));
    expect(screen.getByRole("searchbox")).toHaveValue(query);
    await user.click(screen.getByRole("button", { name: "Réinitialiser" }));
    expect(reset).toHaveBeenCalledOnce();
  });

  it.each([true, false])("écarte un q trop long côté client et serveur (filtres talks : %s)", (advanced) => {
    const q = "a".repeat(201);
    setMockSearchParams(new URLSearchParams({ q }));
    const { result } = renderHook(() => usePaginationUrlParams(statuses, undefined, advanced));
    expect(result.current.apiParams).toEqual(parsePaginationSearchParams({ q }, statuses, undefined, advanced));
    expect(result.current.apiParams.q).toBeUndefined();
    expect(result.current.filterErrors).toContain("La recherche dépasse 200 caractères.");
  });

  it("ignore les filtres avancés des talks lors d'une recherche d'articles", () => {
    const filters = JSON.stringify([{ field: "notes", operator: "contains", values: ["a".repeat(3500)] }]);
    setMockSearchParams(new URLSearchParams({ filters }));
    const { result } = renderHook(() => usePaginationUrlParams(statuses));
    const q = "é".repeat(100);
    act(() => { expect(result.current.setQuery(q)).toBeUndefined(); });
    expect(result.current.apiParams.q).toBe(q);
    expect(result.current.apiParams.filters).toBeUndefined();
    expect(parsePaginationSearchParams({ filters, q }, statuses).filters).toBeUndefined();
  });

  it("refuse une combinaison trop longue et conserve les filtres précédemment acceptés", () => {
    setMockSearchParams("page=3&personal=true");
    const { result } = renderHook(() => usePaginationUrlParams(statuses, undefined, true));
    const filters = [{ field: "notes", operator: "contains", values: ["a".repeat(3500)] }];
    const actions = result.current;
    act(() => {
      expect(actions.applyFilters(filters)).toBeUndefined();
      expect(actions.setQuery("é".repeat(100))).toMatch(/trop long/);
    });
    expect(result.current.filters).toEqual(filters);
    expect(result.current.query).toBe("");
    act(() => { result.current.resetFilters(); });
    expect(result.current).toMatchObject({ page: 1, filters: [], query: "", personal: false });
  });

  it("synchronise le brouillon sans recréer le formulaire après une navigation", () => {
    const form = (value: string) => <CriteriaFilterForm
      fields={[{ value: "title", label: "Titre", kind: "text" }]}
      applied={[{ field: "title", operator: "contains", values: [value] }]}
      onApply={vi.fn()} renderPanel={(criteria, actions) => <>{criteria}{actions}</>}
    />;
    const { rerender } = render(form("Java"));
    const original = screen.getByRole("form", { name: "Filtres avancés" });
    const input = screen.getByRole("textbox", { name: "Valeur" });
    fireEvent.change(input, { target: { value: "Brouillon" } });
    rerender(form("Java"));
    expect(input).toHaveValue("Brouillon");
    rerender(form("Kotlin"));
    expect(screen.getByRole("form", { name: "Filtres avancés" })).toBe(original);
    expect(input).toHaveValue("Kotlin");
  });

  it.each([[" PARIS ", "paris"], ["ancienne-agence", undefined]])(
    "interprète l’agence %s d’un lien d’articles de la même manière côté client et serveur",
    (rawOffice, expectedOffice) => {
      setMockSearchParams(new URLSearchParams({ office: rawOffice }));
      const { result } = renderHook(() => usePaginationUrlParams(statuses));
      expect(result.current.office).toBe(expectedOffice ?? "");
      expect(result.current.apiParams.office).toBe(expectedOffice);
      expect(parsePaginationSearchParams({ office: rawOffice }, statuses).office).toBe(expectedOffice);
    },
  );

  it("efface une recherche d’articles non soumise à la réinitialisation", async () => {
    const onReset = vi.fn();
    render(<ContributionFilters
      statuses={statuses} labels={{ DRAFT: { label: "Brouillon" }, DONE: { label: "Terminé" } }}
      status="DRAFT" onStatusChange={vi.fn()} personalLabel="Mes articles" personalOnly={false}
      onPersonalChange={vi.fn()} query="" onSearch={vi.fn()} searchHint="Titre, personne"
      office="" onOfficeChange={vi.fn()} total={3} onReset={onReset}
    />);
    const user = userEvent.setup();

    await user.click(screen.getByRole("button", { name: "Filtres (1)" }));
    await user.type(screen.getByRole("searchbox"), "Java");
    await user.click(screen.getByRole("button", { name: "Réinitialiser" }));

    expect(screen.getByRole("searchbox")).toHaveValue("");
    expect(onReset).toHaveBeenCalledOnce();
  });

  it("masque la recherche panneau fermé et conserve la saisie à la réouverture", async () => {
    const onPersonalChange = vi.fn();
    render(<ContributionFilters
      statuses={statuses} labels={{ DRAFT: { label: "Brouillon" }, DONE: { label: "Terminé" } }}
      status="DRAFT" onStatusChange={vi.fn()} personalLabel="Mes talks" personalOnly={false}
      onPersonalChange={onPersonalChange} query="Java" onSearch={vi.fn()} searchHint="Titre, personne"
      office="paris" onOfficeChange={vi.fn()} total={3}
    />);
    const user = userEvent.setup();
    expect(screen.getByRole("button", { name: "Mes talks" })).toBeVisible();
    expect(screen.queryByRole("searchbox")).not.toBeInTheDocument();
    const toggle = screen.getByRole("button", { name: "Filtres (3)" });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    toggle.focus();
    await user.keyboard("{Enter}");
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    const search = screen.getByRole("searchbox");
    expect(search).toHaveValue("Java");
    await user.type(search, " 21");
    await user.click(toggle);
    expect(screen.queryByRole("searchbox")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Mes talks" }));
    expect(onPersonalChange).toHaveBeenCalledWith(true);
    await user.click(toggle);
    expect(screen.getByRole("searchbox")).toHaveValue("Java 21");
  });

  it("empêche d’ajouter un 33e filtre", async () => {
    const apply = vi.fn();
    render(<CriteriaFilterForm fields={[{ value: "notes", label: "Notes", kind: "text", optional: true }]}
      applied={Array.from({ length: 32 }, () => ({ field: "notes", operator: "missing", values: [] }))}
      onApply={apply} renderPanel={(criteria, actions) => <>{criteria}{actions}</>} />);
    const next = within(screen.getByRole("group", { name: "Nouveau filtre" }));
    await userEvent.setup().click(next.getByRole("combobox", { name: "Champ" }));
    fireEvent.click(await screen.findByRole("option", { name: "Notes" }));
    expect(screen.getByRole("alert")).toHaveTextContent("au maximum 32 filtres");
    expect(screen.queryByRole("button", { name: "Appliquer les filtres" })).not.toBeInTheDocument();
    expect(apply).not.toHaveBeenCalled();
  });

  it("conserve les filtres appliqués si le texte des critères dépasse la limite", () => {
    const apply = vi.fn();
    render(<CriteriaFilterForm fields={[{ value: "title", label: "Titre", kind: "text" }]}
      applied={[{ field: "title", operator: "contains", values: ["Java"] }]}
      onApply={apply} renderPanel={(criteria, actions) => <>{criteria}{actions}</>} />);
    const input = screen.getByRole("textbox", { name: "Valeur" });
    fireEvent.change(input, { target: { value: "x".repeat(8192) } });
    fireEvent.click(screen.getByRole("button", { name: "Appliquer les filtres" }));
    expect(screen.getByRole("alert")).toHaveTextContent("dépassent 8192 caractères");
    expect(apply).not.toHaveBeenCalled();
    fireEvent.change(input, { target: { value: "Kotlin" } });
    fireEvent.click(screen.getByRole("button", { name: "Appliquer les filtres" }));
    expect(apply).toHaveBeenCalledWith([{ field: "title", operator: "contains", values: ["Kotlin"] }]);
  });

  it("bloque les valeurs multioctets qui dépassent la taille de la requête HTTP", () => {
    const apply = vi.fn();
    render(<CriteriaFilterForm fields={[{ value: "notes", label: "Notes", kind: "text" }]}
      applied={[{ field: "notes", operator: "contains", values: ["Java"] }]}
      onApply={apply} renderPanel={(criteria, actions) => <>{criteria}{actions}</>} />);
    fireEvent.change(screen.getByRole("textbox", { name: "Valeur" }), { target: { value: "é".repeat(800) } });
    fireEvent.click(screen.getByRole("button", { name: "Appliquer les filtres" }));
    expect(screen.getByRole("alert")).toHaveTextContent("lien de recherche est trop long");
    expect(apply).not.toHaveBeenCalled();
  });

  it("ignore les critères invalides et lit le premier paramètre côté serveur comme côté client", () => {
    const first = JSON.stringify([
      { field: "date", operator: "atLeast", values: ["2026-11-26"] },
      { field: "conferenceStatus", operator: "oneOf", values: ["SUBMITTED"] },
    ]);
    const second = JSON.stringify([{ field: "status", operator: "oneOf", values: ["DONE"] }]);
    const server = parsePaginationSearchParams({ filters: [first, second], office: ["paris", "nantes"] }, statuses, undefined, true);
    setMockSearchParams(new URLSearchParams([["filters", first], ["filters", second], ["office", "paris"], ["office", "nantes"]]));
    const { result } = renderHook(() => usePaginationUrlParams(statuses, undefined, true));
    expect(result.current.apiParams).toEqual(server);
    expect(server.office).toBe("paris");
    expect(server.filters).toEqual([{ field: "conferenceStatus", operator: "oneOf", values: ["SUBMITTED"] }]);
    expect(result.current.filterErrors).toEqual([expect.stringContaining("Critère 1 (date / atLeast)")]);
  });

  it("sélectionne un speaker stocké sur un talk même si la recherche annuaire ne renvoie rien", async () => {
    vi.stubGlobal("fetch", vi.fn(async url => String(url).includes("/filter-options")
      ? Response.json({ speakers: [{ name: "Speaker Slack", email: "speaker@example.com" }] })
      : Response.json([])));
    const apply = vi.fn();
    const user = userEvent.setup();
    render(<QueryClientProvider client={new QueryClient()}>
      <TalkFilters query="" setQuery={vi.fn()} resetFilters={vi.fn()} office="" status="All"
        filters={[{ field: "speakers", operator: "oneOf", values: ["name:Speaker existant"] }]}
        applyFilters={apply} personal={false} setPersonal={vi.fn()} total={1} />
    </QueryClientProvider>);
    await user.click(screen.getByRole("button", { name: "Filtres (1)" }));
    await user.type(screen.getByRole("combobox", { name: "Speakers" }), "Speaker Slack");
    await user.click(await screen.findByRole("option", { name: /speaker@example\.com/i }));
    await user.click(screen.getByRole("button", { name: "Appliquer les filtres" }));
    expect(apply).toHaveBeenCalledWith([{
      field: "speakers", operator: "oneOf", values: ["name:Speaker existant", "email:speaker@example.com"],
    }]);
  });

  it("résume les sélections selon la largeur du compteur effectivement affiché", () => {
    const widths = Array(10).fill(76);
    const counters = [...Array(9).fill(26), 36];
    expect(fitAutocompleteTags(76 + 26, widths, counters)).toBe(1);
    expect(fitAutocompleteTags(76 + 25, widths, counters)).toBe(0);
    expect(fitAutocompleteTags(10 * 76, widths, counters)).toBe(-1);
  });

  it("garde le focus sur la recherche après la soumission au clavier", async () => {
    function Search() {
      const [query, setQuery] = useState("");
      return <SearchField query={query} onSearch={setQuery} label="Recherche" hint="Titre" />;
    }
    render(<Search />);
    const search = screen.getByRole("searchbox");
    await userEvent.setup().type(search, "Java{Enter}");
    expect(search).toHaveFocus();
    expect(search).toHaveValue("Java");
  });

  it("cumule les choix enchaînés avant la fin de la navigation", () => {
    const { result } = renderHook(() => usePaginationUrlParams(statuses, undefined, true));
    act(() => {
      result.current.setQuery("Java");
      result.current.setOffice("paris");
      result.current.setStatus("DRAFT");
      result.current.setPersonal(true);
    });
    expect(result.current.apiParams).toEqual({ page: 0, pageSize: 10, q: "Java", office: "paris", status: "DRAFT", personal: true });
  });

  it("repart en première page et conserve les autres critères", () => {
    setMockSearchParams("page=3&status=DRAFT&personal=true&office=paris");
    const { result } = renderHook(() => usePaginationUrlParams(statuses, undefined, true));
    act(() => result.current.setQuery("Élodie Java"));
    expect(result.current.apiParams).toEqual({ page: 0, pageSize: 10, status: "DRAFT", personal: true, q: "Élodie Java", office: "paris" });
    act(() => result.current.setPage(2));
    expect(result.current.apiParams.q).toBe("Élodie Java");
    expect(result.current.apiParams.page).toBe(1);
    act(() => { result.current.resetFilters(); });
    expect(result.current.apiParams).toEqual({ page: 0, pageSize: 10, status: undefined, personal: undefined, q: undefined, office: undefined });
  });

  it("utilise les mêmes critères pour le préchargement serveur", () => {
    expect(parsePaginationSearchParams({ page: "2", q: "  Java  ", office: "paris", status: "DRAFT" }, statuses))
      .toEqual({ page: 1, pageSize: 10, q: "Java", office: "paris", status: "DRAFT", personal: undefined });
  });

  it.each([talkApi.getTalks, postApi.getPosts])("transmet la recherche et l’agence à l’API", async (getItems) => {
    const fetchMock = vi.fn<(url: string) => Promise<Response>>(async () => Response.json({ items: [], total: 0, page: 0, pageSize: 10, totalPages: 0 }));
    vi.stubGlobal("fetch", fetchMock);
    await getItems({ page: 0, pageSize: 10, q: "Élodie C++", office: "paris" });
    const url = new URL(String(fetchMock.mock.calls[0][0]), "http://localhost");
    expect(url.searchParams.get("q")).toBe("Élodie C++");
    expect(url.searchParams.get("office")).toBe("paris");
  });
});
