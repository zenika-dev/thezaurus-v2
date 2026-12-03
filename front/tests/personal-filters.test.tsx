import { Suspense } from "react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { SessionProvider } from "next-auth/react";
import { act, screen, within, waitFor } from "@testing-library/react";
import { render } from "./render-with-calendar";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { BlogPostsList } from "@/features/blog-posts/ui/BlogPostsList";
import { TalkTable } from "@/features/talks/ui/TalkTable";
import { Role } from "@/shared/api";
import { resetMockSearchParams, setMockSearchParams } from "./setup";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

const samplePosts = [
  { id: "mine", title: "Mon brouillon", writers: [{ name: "Bob", email: "bob@zenika.com" }, { name: "Alice", email: " ALICE@ZENIKA.COM " }], status: "DRAFT", tags: [], creationDate: "01-01-2026" },
  { id: "published", title: "Ma publication", writers: [{ name: "Alice", email: "alice@zenika.com" }], status: "PUBLISHED", tags: [], creationDate: "01-01-2026" },
  { id: "namesake", title: "Homonyme", writers: [{ name: "Alice", email: undefined }], status: "DRAFT", tags: [], creationDate: "01-01-2026" },
];

const sampleTalks = [
  { id: "mine", title: "Mon talk", speakers: [{ name: "Bob", email: "bob@zenika.com" }, { name: "Alice", email: " ALICE@ZENIKA.COM " }], status: "DRAFT", visibility: "PUBLIC" },
  { id: "namesake", title: "Autre talk", speakers: [{ name: "Alice", email: "" }], status: "DRAFT", visibility: "PUBLIC" },
];

function setupPostsFetch(email: string | null = "alice@zenika.com", failDelete = false) {
  vi.stubGlobal("fetch", vi.fn(async (url: string, init?: RequestInit) => {
    if (init?.method === "DELETE") {
      if (failDelete) {
        return new Response(null, { status: 403 });
      }
      return Response.json({});
    }
    const parsed = new URL(url, "http://localhost");
    const statusParam = parsed.searchParams.get("status");
    const personalParam = parsed.searchParams.get("personal");

    let filtered = samplePosts;
    if (personalParam === "true") {
      if (!email) {
        filtered = [];
      } else {
        const norm = email.trim().toLowerCase();
        filtered = filtered.filter(p => p.writers.some(w => w.email && w.email.trim().toLowerCase() === norm));
      }
    }
    if (statusParam && statusParam !== "All") {
      filtered = filtered.filter(p => p.status === statusParam);
    }

    if (parsed.searchParams.has("q") || parsed.searchParams.has("office")) {
      filtered = [];
    }

    return Response.json({
      items: filtered,
      total: filtered.length,
      page: 0,
      pageSize: 10,
      totalPages: Math.ceil(filtered.length / 10),
    });
  }));
}

function setupTalksFetch(email: string | null = "alice@zenika.com") {
  vi.stubGlobal("fetch", vi.fn(async (url: string) => {
    const parsed = new URL(url, "http://localhost");
    if (parsed.pathname.endsWith("/talk-formats")) return Response.json([]);
    const statusParam = parsed.searchParams.get("status");
    const personalParam = parsed.searchParams.get("personal");
    const filters = JSON.parse(parsed.searchParams.get("filters") ?? "[]") as { field: string; values: string[] }[];

    let filtered = sampleTalks.filter(talk => filters.every(
      filter => filter.field !== "status" || filter.values.includes(talk.status)
    ));
    if (personalParam === "true") {
      if (!email) {
        filtered = [];
      } else {
        const norm = email.trim().toLowerCase();
        filtered = filtered.filter(t => t.speakers.some(s => s.email && s.email.trim().toLowerCase() === norm));
      }
    }
    if (statusParam && statusParam !== "All") {
      filtered = filtered.filter(t => t.status === statusParam);
    }

    return Response.json({
      items: filtered,
      total: filtered.length,
      page: 0,
      pageSize: 10,
      totalPages: Math.ceil(filtered.length / 10),
    });
  }));
}

function renderPosts(role: Role = "CONSULTANT", email: string | null = "alice@zenika.com", failDelete = false) {
  resetMockSearchParams();
  setupPostsFetch(email, failDelete);
  const client = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity, retry: false } } });
  const view = render(
    <SessionProvider session={{ user: { name: "Alice", email, roles: [role] }, expires: "2099-01-01" }}>
      <QueryClientProvider client={client}>
        <Suspense fallback={<div>Loading...</div>}>
          <BlogPostsList />
        </Suspense>
      </QueryClientProvider>
    </SessionProvider>,
  );
  return { ...view, client };
}

describe("Mes articles", () => {
  it("conserve le formulaire et affiche l’échec d’une suppression optimiste", async () => {
    const user = userEvent.setup();
    renderPosts("CONSULTANT", "alice@zenika.com", true);

    vi.spyOn(window, "confirm").mockReturnValue(true);
    const link = await screen.findByRole("link", { name: "Mon brouillon" });
    expect(link).toHaveAttribute("href", "/?post=mine");
    // Next routing is mocked by setup.ts; follow the link's search params.
    act(() => setMockSearchParams("post=mine"));
    const title = await screen.findByRole("textbox", { name: /Titre/ });
    await user.clear(title);
    await user.type(title, "Travail conservé");
    await user.click(screen.getByRole("button", { name: "Supprimer" }));
    expect(await screen.findByText("La suppression a échoué. Vous pouvez réessayer.")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: /Titre/ })).toHaveValue("Travail conservé");
  });

  it("explique les cinq étapes uniquement dans le popup d’information", async () => {
    const user = userEvent.setup();
    renderPosts();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await user.click(await screen.findByRole("button", { name: "Comprendre les étapes des articles" }));
    const popup = await screen.findByRole("dialog", { name: "Les étapes d’un article" });
    expect(within(popup).getAllByRole("listitem")).toHaveLength(5);
    expect(within(popup).getByText("Prêt à publier")).toBeInTheDocument();
    expect(within(popup).getByText(/travail éditorial est terminé/)).toBeInTheDocument();
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(await screen.findByRole("button", { name: "Comprendre les étapes des articles" })).toHaveFocus();
  });

  it.each(Role)("inclut les coauteurs par email et cumule le statut pour %s", async (role) => {
    const user = userEvent.setup();
    renderPosts(role);
    expect(await screen.findByText("Homonyme")).toBeInTheDocument();

    const personalBtn = await screen.findByRole("button", { name: "Mes articles" });
    await user.click(personalBtn);
    await waitFor(() => expect(screen.getByRole("button", { name: "Mes articles" })).toHaveAttribute("aria-pressed", "true"));
    expect(await screen.findByText("Mon brouillon")).toBeInTheDocument();
    expect(screen.queryByText("Homonyme")).not.toBeInTheDocument();

    await user.click(await screen.findByRole("button", { name: /^Filtres/ }));
    const draftBtn = await screen.findByRole("button", { name: "En rédaction" });
    await user.click(draftBtn);
    await waitFor(() => expect(screen.queryByText("Ma publication")).not.toBeInTheDocument());

    const resetBtn = await screen.findByRole("button", { name: "Réinitialiser" });
    await user.click(resetBtn);
    expect(await screen.findByText("Homonyme")).toBeInTheDocument();
    expect(await screen.findByText("Ma publication")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Mes articles" })).toHaveAttribute("aria-pressed", "false");
  });

  it.each(["q=inexistant", "office=paris"])("affiche l’état vide des articles filtrés avec %s", async (params) => {
    renderPosts();
    expect(await screen.findByText("Homonyme")).toBeInTheDocument();
    act(() => setMockSearchParams(params));
    expect(await screen.findByText("Aucun article ne correspond aux filtres sélectionnés.")).toBeVisible();
  });

  it("ne rapproche pas les auteurs sans email d'une session sans email", async () => {
    renderPosts("CONSULTANT", null);
    const personalBtn = await screen.findByRole("button", { name: "Mes articles" });
    await userEvent.setup().click(personalBtn);
    await waitFor(() => {
      expect(screen.queryByText("Homonyme")).not.toBeInTheDocument();
      expect(screen.getByText("Aucun article ne correspond aux filtres sélectionnés.")).toBeInTheDocument();
    });
  });

  it("revient désactivé après fermeture et réouverture de la page", async () => {
    const user = userEvent.setup();
    const view = renderPosts();
    expect(await screen.findByText("Homonyme")).toBeInTheDocument();

    const personalBtn = await screen.findByRole("button", { name: "Mes articles" });
    await user.click(personalBtn);
    await waitFor(() => expect(screen.getByRole("button", { name: "Mes articles" })).toHaveAttribute("aria-pressed", "true"));

    await user.click(screen.getByRole("button", { name: "Mes articles" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "Mes articles" })).toHaveAttribute("aria-pressed", "false"));
    expect(await screen.findByText("Homonyme")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Mes articles" }));
    await waitFor(() => expect(screen.getByRole("button", { name: "Mes articles" })).toHaveAttribute("aria-pressed", "true"));

    view.unmount();
    renderPosts();
    expect(await screen.findByText("Homonyme")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Mes articles" })).toHaveAttribute("aria-pressed", "false");
  });
});

describe("Mes talks", () => {
  it.each(Role.flatMap((role) => [
    { role, mobile: false },
    { role, mobile: true },
  ]))("filtre les speakers pour $role (mobile : $mobile) et ne confond pas nom et email", async ({ role, mobile }) => {
    vi.stubGlobal("matchMedia", (query: string) => ({
      matches: mobile && query === "(max-width: 767px)",
      media: query,
      onchange: null,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      addListener: vi.fn(),
      removeListener: vi.fn(),
      dispatchEvent: vi.fn(),
    }));
    resetMockSearchParams();
    setupTalksFetch("alice@zenika.com");
    const client = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity, retry: false } } });
    render(
      <SessionProvider session={{ user: { name: "Alice", email: "alice@zenika.com", roles: [role] }, expires: "2099-01-01" }}>
        <QueryClientProvider client={client}>
          <Suspense fallback={<div>Loading...</div>}>
            <TalkTable />
          </Suspense>
        </QueryClientProvider>
      </SessionProvider>,
    );
    const user = userEvent.setup();
    expect(await screen.findByText("Autre talk")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Autre talk" })).toHaveAttribute("href", "/?talk=namesake");
    if (mobile) {
      expect(screen.getByRole("list", { name: "Talks" })).toBeInTheDocument();
      expect(screen.queryByRole("table")).not.toBeInTheDocument();
      expect(screen.getByRole("list", { name: "Talks" })).toHaveTextContent("Conférence");
    } else {
      expect(screen.getByRole("table")).toBeInTheDocument();
      expect(screen.queryByRole("list", { name: "Talks" })).not.toBeInTheDocument();
    }

    const personalBtn = await screen.findByRole("button", { name: "Mes talks" });
    await user.click(personalBtn);
    await waitFor(() => expect(screen.getByRole("button", { name: "Mes talks" })).toHaveAttribute("aria-pressed", "true"));
    expect(await screen.findByText("Mon talk")).toBeInTheDocument();
    expect(screen.queryByText("Autre talk")).not.toBeInTheDocument();

    await user.click(await screen.findByRole("button", { name: /^Filtres/ }));
    const requestsBeforeEditing = vi.mocked(globalThis.fetch).mock.calls.length;
    expect(screen.queryByRole("button", { name: "Appliquer les filtres" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Nouveau filtre" })).not.toBeInTheDocument();
    expect(screen.getByRole("group", { name: "Nouveau filtre" })).toBeVisible();
    expect(screen.queryByRole("combobox", { name: "Statut" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("combobox", { name: "Champ" }));
    await user.click(await screen.findByRole("option", { name: "Statut" }));
    expect(screen.getByRole("group", { name: "Nouveau filtre" })).toBeVisible();
    expect(screen.getByRole("button", { name: "Retirer le filtre Statut" })).toBeVisible();
    await user.click(screen.getByRole("combobox", { name: "Statut" }));
    await user.click(await screen.findByRole("option", { name: "Accepté" }));
    await user.keyboard("{Escape}");
    expect(screen.getByText("Mon talk")).toBeInTheDocument();
    expect(vi.mocked(globalThis.fetch).mock.calls).toHaveLength(requestsBeforeEditing);

    const apply = screen.getByRole("button", { name: "Appliquer les filtres" });
    const panelToggle = screen.getByRole("button", { name: "Filtres" });
    expect(panelToggle.nextElementSibling).toBe(apply);
    expect(apply.nextElementSibling).toBe(screen.getByRole("button", { name: "Effacer les filtres" }));
    await user.click(apply);
    await waitFor(() => expect(screen.queryByText("Mon talk")).not.toBeInTheDocument());

    const filtersToggle = await screen.findByRole("button", { name: "Filtres (1)" });
    if (filtersToggle.getAttribute("aria-expanded") === "false") await user.click(filtersToggle);
    expect(screen.queryByRole("button", { name: "Appliquer les filtres" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Retirer le filtre Statut" }));
    await user.click(screen.getByRole("button", { name: "Appliquer les filtres" }));
    expect(await screen.findByText("Mon talk")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Mes talks" })).toHaveAttribute("aria-pressed", "true");
  });
});
