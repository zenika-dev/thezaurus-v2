"use client";

import Link from "next/link";
import { ConferenceTalkLinks } from "./ConferenceTalkLinks";

import { useConferences } from "@/features/conferences/model";
import {
  ConferenceData,
  formatConferenceDate,
  getConferenceYear,
  formatLocation,
} from "@/entities/conference";
import { StatusTag, TypeTag } from "@/features/conferences/ui";
import { FilterChip, Surface } from "@/shared/ui";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import dynamic from "next/dynamic";
import { conferenceApi } from "@/entities/conference";
import { usePendingUrlState } from "@/shared/lib/usePendingUrlState";
import { useDetailUrl } from "@/shared/lib/useDetailUrl";
import { DetailUrlFeedback } from "@/shared/ui/DetailUrlFeedback";
import { CopyDetailLinkButton } from "@/shared/ui/CopyDetailLinkButton";
import TextField from "@mui/material/TextField";
import MenuItem from "@mui/material/MenuItem";
import { ConferenceType } from "@/shared/api";
import { FilterPanel } from "@/shared/ui/FilterPanel";
import { SearchField } from "@/shared/ui/SearchField";
import dayjs from "dayjs";
import {
  MapPin,
  Calendar,
  ExternalLink as ExternalLinkIcon,
  Funnel,
} from "lucide-react";

const ConferenceDetailsDialog = dynamic(() => import("./ConferenceDetailsDialog").then(m => m.ConferenceDetailsDialog), { ssr: false });

export function ConferencesList() {
  const { conferences } = useConferences();
  const detail = useDetailUrl("conference", "conferences", conferences, conferenceApi.getConference);

  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const pendingParamsRef = usePendingUrlState(params.toString());
  const query = params.get("q") ?? "";
  const type = params.get("type");
  const typeFilter = ConferenceType.find(option => option === type) ?? "";
  const cfp = params.get("cfp");
  const statusFilter = cfp === "Open" || cfp === "Closed" || cfp === "None" ? cfp : "All";
  const year = params.get("year") ?? "";
  const yearFilter = /^\d{4}$/.test(year) ? Number(year) : "All";
  const order = params.get("sort");
  const sort = order === "submitted" || order === "accepted" ? order : "default";

  function updateFilters(changes: Record<string, string>) {
    const next = new URLSearchParams(pendingParamsRef.current);
    for (const [key, value] of Object.entries(changes)) {
      if (value) next.set(key, value);
      else next.delete(key);
    }
    const search = next.toString();
    pendingParamsRef.current = search;
    router.push(search ? `${pathname}?${search}` : pathname, { scroll: false });
  }

  const currentYear = new Date().getFullYear();
  const years = [...new Set([
    currentYear, currentYear + 1,
    ...conferences.map(conference => getConferenceYear(conference.date)).filter(Number.isFinite),
  ])].sort((left, right) => right - left);

  const normalize = (value: string) => value.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
  const words = normalize(query).trim().split(/\s+/).filter(Boolean);
  const filteredConferences = conferences.filter((conference) => {
    if (words.length) {
      const text = normalize([conference.name, conference.location.city, conference.location.country, conference.location.address].filter(Boolean).join(" "));
      if (!words.every(word => text.includes(word))) return false;
    }
    if (typeFilter && conference.type !== typeFilter) return false;
    if (statusFilter !== "All" && conference.cfpStatus !== statusFilter) {
      return false;
    }
    if (yearFilter !== "All") {
      const confYear = getConferenceYear(conference.date);
      if (confYear !== yearFilter) return false;
    }
    return true;
  });
  if (sort !== "default") {
    filteredConferences.sort((left, right) => {
      const difference = sort === "submitted"
        ? right.submittedTalksAmount - left.submittedTalksAmount
        : (right.acceptedTalksAmount ?? 0) - (left.acceptedTalksAmount ?? 0);
      return difference || left.name.localeCompare(right.name, "fr") || left.id.localeCompare(right.id);
    });
  }

  return (
    <div className="flex flex-col gap-6">
      <FilterPanel total={filteredConferences.length} activeCount={Number(Boolean(query)) + Number(Boolean(typeFilter)) + Number(statusFilter !== "All") + Number(yearFilter !== "All")}>
        <SearchField query={query} onSearch={value => updateFilters({ q: value })} label="Rechercher une conférence" hint="Nom, ville, pays ou adresse" />
      <div className="flex items-center gap-6 flex-wrap">
        <TextField select label="Type" size="small" value={typeFilter} onChange={event => updateFilters({ type: event.target.value })} sx={{ minWidth: 180 }}>
          <MenuItem value="">Tous les types</MenuItem>
          {ConferenceType.map(type => <MenuItem key={type} value={type}>{type}</MenuItem>)}
        </TextField>
        <div className="flex items-center gap-2 flex-wrap">
          <Funnel size={14} className="text-text-muted shrink-0" />
          <span className="text-xs text-text-muted mr-2">Année :</span>
          {(["All", ...years] as const).map((year) => (
            <FilterChip
              key={year}
              label={year === "All" ? "Toutes" : year.toString()}
              active={yearFilter === year}
              onClick={() => updateFilters({ year: year === "All" ? "" : String(year) })}
            />
          ))}
        </div>
        <div className="flex items-center gap-2 flex-wrap">
          <span className="text-xs text-text-muted mr-2">Statut CFP :</span>
          {(["All", "Open", "Closed", "None"] as const).map((status) => (
            <FilterChip
              key={status}
              label={{ All: "Tous", Open: "Ouvert", Closed: "Fermé", None: "Sans CFP" }[status]}
              active={statusFilter === status}
              onClick={() => updateFilters({ cfp: status === "All" ? "" : status })}
            />
          ))}
        </div>

        <label className="flex items-center gap-2 text-xs text-text-muted">
          Trier par :
          <select
            value={sort}
            onChange={(event) => updateFilters({ sort: event.target.value === "default" ? "" : event.target.value })}
            className="rounded-lg border border-border bg-surface px-2 py-1.5 text-text"
          >
            <option value="default">Ordre initial</option>
            <option value="submitted">Soumissions décroissantes</option>
            <option value="accepted">Acceptations décroissantes</option>
          </select>
        </label>

        {(statusFilter !== "All" || yearFilter !== "All" || sort !== "default" || query || typeFilter) && (
          <button
            onClick={() => {
              updateFilters({ q: "", type: "", cfp: "", year: "", sort: "" });
            }}
            className="flex text-xs items-center font-sans gap-1 cursor-pointer text-link border border-primary/20 px-3 py-1 rounded-2xl bg-primary/10 transition-colors no-underline hover:bg-primary/20 hover:text-link"
          >
            Réinitialiser
          </button>
        )}

        <div className="ml-auto">
          <a
            href={`https://developers.events/#/${currentYear}/cfp`}
            target="_blank"
            rel="noopener noreferrer"
            className="flex text-xs items-center gap-1 text-link px-3 py-1.5 rounded-2xl transition-colors no-underline hover:bg-primary/10 hover:text-link"
          >
            developers.events <ExternalLinkIcon size={14} />
          </a>
        </div>
      </div>

      </FilterPanel>
      <DetailUrlFeedback loading={detail.loading} error={detail.error} onClose={detail.close} onRetry={detail.retry} />
      {detail.selected && detail.selectedId && <ConferenceDetailsDialog conference={detail.selected} onClose={detail.close} />}
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
        {filteredConferences.map(
          (conference: ConferenceData, index: number) => {
            const cfpOpeningDateJs = conference.cfpOpeningDate
              ? dayjs(conference.cfpOpeningDate)
              : null;
            const cfpClosingDateJs = conference.cfpClosingDate
              ? dayjs(conference.cfpClosingDate)
              : null;
            const isClosedByDate =
              cfpClosingDateJs && cfpClosingDateJs.isValid()
                ? dayjs().isAfter(cfpClosingDateJs, "day")
                : false;
            const isNotYetOpenByDate =
              cfpOpeningDateJs && cfpOpeningDateJs.isValid()
                ? dayjs().isBefore(cfpOpeningDateJs, "day")
                : false;

            return (
              <Surface
                key={`${conference.id}-${statusFilter}-${yearFilter}`}
                className="p-6 flex flex-col gap-2 animate-fade-in-up transition-shadow hover:shadow-md"
                style={{ animationDelay: `${index * 50}ms` }}
              >
                <div className="flex flex-wrap justify-between items-start gap-4">
                  <div className="flex min-w-0 flex-1 flex-col gap-2">
                    <Link href={detail.href(conference.id)} scroll={false} className="font-bold text-text wrap-anywhere text-left cursor-pointer bg-transparent border-0 p-0">
                      {conference.name}
                    </Link>
                    <div className="flex flex-col gap-1.5 text-xs text-text-muted">
                      <span className="flex items-center gap-1.5">
                        <MapPin
                          size={14}
                          className="text-text-muted shrink-0"
                        />
                        {formatLocation(conference.location)}
                      </span>
                      <span className="flex items-center gap-1.5">
                        <Calendar
                          size={14}
                          className="text-text-muted shrink-0"
                        />
                        {formatConferenceDate(conference.date)}
                      </span>
                      {conference.type && (
                        <div className="mt-0.5">
                          <TypeTag type={conference.type} small />
                          <span className="text-[10px]">
                            {" "}
                            · {conference.reach}
                          </span>
                        </div>
                      )}
                    </div>
                  </div>
                  <div className="flex flex-col items-end gap-1 shrink-0">
                    <StatusTag status={conference.cfpStatus} />
                    <CopyDetailLinkButton path="/conferences" parameter="conference" id={conference.id} iconOnly label={`Copier le lien vers la conférence : ${conference.name}`} />
                  </div>
                </div>
                <div className="flex flex-wrap gap-2 items-center justify-between text-xs mt-2 text-text-muted">
                  <ConferenceTalkLinks conference={conference} />
                  {conference.cfpLink && conference.cfpStatus !== "None" && (
                    <>
                      <a
                        href={conference.cfpLink}
                        target="_blank"
                        rel="noopener noreferrer"
                        className={`flex items-center gap-1 text-link no-underline hover:underline ${isClosedByDate ? "text-text-muted hover:no-underline" : ""}`}
                      >
                        {conference.cfpStatus === "Open"
                          ? isNotYetOpenByDate
                            ? `CFP ouvre le ${cfpOpeningDateJs!.format("DD/MM/YYYY")}`
                            : cfpClosingDateJs && cfpClosingDateJs.isValid()
                              ? `CFP ouvert jusqu'au ${cfpClosingDateJs.format("DD/MM/YYYY")}`
                              : "CFP ouvert"
                          : "CFP fermé"}{" "}
                        <ExternalLinkIcon size={14} />
                      </a>
                    </>
                  )}
                </div>
              </Surface>
            );
          },
        )}

        {filteredConferences.length === 0 && (
          <div className="p-8 text-center text-text-muted border border-border rounded-2xl md:col-span-2 lg:col-span-3">
            Aucune conférence ne correspond à ces critères.
          </div>
        )}
      </div>
    </div>
  );
}
