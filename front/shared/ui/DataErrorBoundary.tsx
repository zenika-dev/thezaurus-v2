"use client";

import { ErrorBoundary } from "react-error-boundary";
import Link from "next/link";
import Alert from "@mui/material/Alert";
import Button from "@mui/material/Button";
import type { ReactNode } from "react";

function ErrorFallback({ resetErrorBoundary, resetHref }: {
  resetErrorBoundary: () => void;
  resetHref?: string;
}) {
  return (
    <Alert
      severity="error"
      action={
        <>
          {resetHref && <Button component={Link} href={resetHref} size="small" color="inherit" onClick={resetErrorBoundary}>
            Ouvrir sans filtres
          </Button>}
          <Button size="small" color="inherit" onClick={resetErrorBoundary}>Réessayer</Button>
        </>
      }
      sx={{ m: 2 }}
    >
      Erreur lors du chargement des données.
    </Alert>
  );
}

export function DataErrorBoundary({ children, resetHref }: { children: ReactNode; resetHref?: string }) {
  return (
    <ErrorBoundary fallbackRender={props => <ErrorFallback {...props} resetHref={resetHref} />}>
      {children}
    </ErrorBoundary>
  );
}
