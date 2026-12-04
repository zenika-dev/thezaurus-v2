"use client";

import Link from "next/link";

import { useDetailUrl } from "@/shared/lib/useDetailUrl";
import { DetailUrlFeedback } from "@/shared/ui/DetailUrlFeedback";
import { CopyDetailLinkButton } from "@/shared/ui/CopyDetailLinkButton";
import { postApi } from "@/entities/post";
import { BlogPostStatus } from "@/shared/api";
import { ContributionFilters, PaginationBar, Surface } from "@/shared/ui";
import { SpeakerChip } from "@/entities/user";
import { blogPostStatusConfig } from "@/entities/post";
import dynamic from "next/dynamic";
import { usePosts } from "@/features/blog-posts/model";
import { usePaginationUrlParams } from "@/shared/lib";
import { StatusTag } from "./BlogPostTags";
import { BlogPostWorkflowHelp } from "./BlogPostWorkflowHelp";
import { BlogPostVisualButton } from "./BlogPostVisualButton";

const BlogPostDetailsDialog = dynamic(
  () => import("./BlogPostDetailsDialog").then((m) => ({ default: m.BlogPostDetailsDialog })),
  { ssr: false }
);

export function BlogPostsList() {
  const {
    page,
    pageSize,
    query,
    filterErrors,
    setQuery,
    office,
    setOffice,
    status,
    personal,
    setStatus,
    setPersonal,
    setPage,
    setPageSize,
    resetFilters,
    apiParams,
  } = usePaginationUrlParams(BlogPostStatus);

  const { posts, total, totalPages, updatePost, deletePost } = usePosts(apiParams);

  const detail = useDetailUrl("post", "posts", posts, postApi.getPost);
  const { selected: selectedPost, selectedId: selectedPostId, select: setSelectedPostId } = detail;

  return (
    <div className="flex flex-col flex-1">
      <div className="flex items-start gap-2 flex-wrap mb-4 shrink-0">
        <ContributionFilters
          query={query}
          searchError={filterErrors[0]}
          onSearch={setQuery}
          office={office}
          onOfficeChange={setOffice}
          total={total}
          searchHint="Titre, nom ou e-mail de l’auteur, tags"
          statuses={BlogPostStatus}
          labels={blogPostStatusConfig}
          status={status}
          onStatusChange={setStatus}
          personalLabel="Mes articles"
          personalOnly={personal}
          onPersonalChange={setPersonal}
          onReset={resetFilters}
        />
        <BlogPostWorkflowHelp />
      </div>

      <div className="grid gap-3 [grid-template-columns:repeat(auto-fill,minmax(min(100%,460px),1fr))] mb-4">
        {posts.map((post) => (
          <Surface
            key={post.id}
            className="p-4 flex flex-col justify-between rounded-2xl
              transition-colors duration-200 hover:bg-surface-muted min-h-[110px]"
          >
            <div className="flex justify-between items-start gap-2">
              <Link href={detail.href(post.id)} scroll={false} className="font-bold text-text text-left bg-transparent border-0 p-0 cursor-pointer wrap-anywhere">{post.title}</Link>
              <div className="shrink-0 flex items-center gap-1">
                <StatusTag status={post.status} />
                <BlogPostVisualButton post={post} iconOnly />
                <CopyDetailLinkButton path="/blog-posts" parameter="post" id={post.id} iconOnly label={`Copier le lien vers l’article : ${post.title}`} />
              </div>
            </div>

            <div className="flex flex-col gap-1.5 mt-3">
              <div className="flex gap-1 items-center flex-wrap">
                {post.writers.map((writer, index) => (
                  <SpeakerChip key={index} name={writer.name} email={writer.email} />
                ))}
                <span className="text-sm text-text-muted">{post.creationDate}</span>
              </div>
              <div className="flex gap-1 mt-0.5 flex-wrap">
                {post.tags.slice(0, 5).map((tag) => (
                  <span
                    key={tag}
                    className="px-2 py-0.5 rounded-full text-xs bg-surface-muted text-text-muted font-medium"
                  >
                    {tag}
                  </span>
                ))}
              </div>
            </div>
          </Surface>
        ))}

        {posts.length === 0 && (
          <div className="p-8 text-center text-text-muted border border-border rounded-2xl col-span-full">
            {personal || status !== "All" || query || office
              ? "Aucun article ne correspond aux filtres sélectionnés."
              : "Aucun article de blog pour le moment."}
          </div>
        )}
      </div>

      <PaginationBar
        page={page}
        pageSize={pageSize}
        total={total}
        totalPages={totalPages}
        onPageChange={setPage}
        onPageSizeChange={setPageSize}
        label="Articles par page :"
      />

      <DetailUrlFeedback loading={detail.loading} error={detail.error} onClose={detail.close} onRetry={detail.retry} />
      <BlogPostDetailsDialog
        post={selectedPost}
        open={!!selectedPostId && !!selectedPost}
        onClose={() => setSelectedPostId(null)}
        onUpdate={updatePost}
        onDelete={deletePost}
      />
    </div>
  );
}
