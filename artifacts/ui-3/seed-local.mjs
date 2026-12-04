// Données synthétiques réservées à l’API UI 3 et aux collections ui3_search_audit.
const base = "http://localhost:8083";
const me = await fetch(`${base}/api/me`).then(r => r.json());
if (me.email !== "dev@zenika.com") throw new Error("API locale de développement attendue");
async function create(path, data) {
  const existing = await fetch(`${base}${path}/${data.id}`);
  if (existing.ok) return;
  const response = await fetch(`${base}${path}`, {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(data),
  });
  if (!response.ok) throw new Error(`${path}: ${response.status} ${await response.text()}`);
}
const conferences = [
  { id: "ui3-conf-1", name: "DevFest Lyon", location: { city: "Lyon", country: "France" }, date: { start: "2026-11-20", end: "2026-11-21", precision: "DAY" }, cfpStatus: "Open", cfpLink: "https://example.org/cfp", type: "Technique" },
  { id: "ui3-conf-2", name: "Journées Java Nantes", location: { city: "Nantes", country: "France" }, date: { start: "2027-03-12", end: "2027-03-12", precision: "DAY" }, cfpStatus: "Closed", type: "Technique généraliste" },
  { id: "ui3-conf-3", name: "Rencontres produit Montréal", location: { city: "Montréal", country: "Canada" }, date: { start: "2026-12-04", end: "2026-12-04", precision: "DAY" }, cfpStatus: "None", type: "Marketing / business" },
];
for (const conference of conferences) await create("/conferences", { ...conference, reach: "Nationale" });
for (let i = 1; i <= 12; i++) {
  const title = i === 12 ? "Sécurité des applications Java" : `Découvrir Java — atelier ${String(i).padStart(2, "0")}`;
  const people = [{ name: i === 12 ? "Élodie Martin" : "Camille Dupont", email: i === 12 ? "elodie@example.test" : "camille@example.test" }, { name: "Développement local", email: "dev@zenika.com" }];
  await create("/talks", { id: `ui3-talk-${i}`, title, description: "Démonstration locale de recherche et de pagination.", speakers: people, office: i === 2 ? "nantes" : "paris", conference: { id: conferences[i === 12 ? 0 : 1].id }, status: "DRAFT", visibility: "PUBLIC", format: "quickie", date: "2026-11-04", language: "francais" });
  await create("/blog-posts", { id: `ui3-post-${i}`, title, writers: people, tags: i === 12 ? ["sécurité", "java"] : ["java"], office: i === 2 ? "nantes" : "paris", status: "DRAFT", creationDate: "2026-11-01T00:00:00" });
  // Le writer Firestore existant stocke l’enum Office en majuscules alors que le reader
  // attend la valeur JSON minuscule. Normalisation des seules fixtures de cet audit.
  const fixtureUrl = `http://localhost:9000/v1/projects/local-dev/databases/(default)/documents/ui3_search_audit_blog_posts/ui3-post-${i}?updateMask.fieldPaths=office`;
  const normalized = await fetch(fixtureUrl, { method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ fields: { office: { stringValue: i === 2 ? "nantes" : "paris" } } }) });
  if (!normalized.ok) throw new Error(`Normalisation fixture : ${normalized.status}`);
}
console.log("3 conférences, 12 talks et 12 articles synthétiques prêts sur localhost:8083.");
