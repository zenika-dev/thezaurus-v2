import Link from "next/link";
import type { ConferenceData } from "@/entities/conference";
import type { FilterCriterion } from "@/shared/api/filter-criteria";

const submitted = ["SUBMITTED", "ACCEPTED", "REJECTED"];

function talksHref(conferenceId: string, statuses: string[]) {
  const filters: FilterCriterion[] = [
    { field: "conference", operator: "oneOf", values: [conferenceId.startsWith("name:") || conferenceId.startsWith("id:") ? `id:${conferenceId}` : conferenceId] },
    { field: "conferenceStatus", operator: "oneOf", values: statuses },
  ];
  return `/talks?${new URLSearchParams({ filters: JSON.stringify(filters) })}`;
}

export function ConferenceTalkLinks({ conference }: { conference: ConferenceData }) {
  const links = [
    { count: conference.submittedTalksAmount, singular: "soumis", plural: "soumis", statuses: submitted },
    { count: conference.pendingTalksAmount ?? 0, singular: "en attente", plural: "en attente", statuses: ["SUBMITTED"] },
    { count: conference.acceptedTalksAmount ?? 0, singular: "accepté", plural: "acceptés", statuses: ["ACCEPTED"] },
    { count: conference.rejectedTalksAmount ?? 0, singular: "refusé", plural: "refusés", statuses: ["REJECTED"] },
  ];
  return (
    <>
      {links.map(({ count, singular, plural, statuses }) => {
        const label = `${count} ${count === 1 ? `talk ${singular}` : `talks ${plural}`}`;
        return (
          <Link key={singular} className="text-link underline" href={talksHref(conference.id, statuses)}
            aria-label={`${label} — ${conference.name}`}>
            {label}
          </Link>
        );
      })}
    </>
  );
}
