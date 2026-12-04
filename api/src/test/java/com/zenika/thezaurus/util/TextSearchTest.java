package com.zenika.thezaurus.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TextSearchTest {
    @Test
    void combinesWordsAcrossFieldsIgnoringAccentsAndCase() {
        assertTrue(TextSearch.matches("  elodie  sécurité ", "Sécurité Java", "Élodie Martin"));
        assertFalse(TextSearch.matches("elodie rust", "Sécurité Java", "Élodie Martin"));
    }

    @Test
    void separatesFragmentsWithNonBreakingSpaces() {
        assertTrue(TextSearch.matches("kube\u00a0paris", "Kubernetes", "Paris"));
        assertTrue(TextSearch.matches("\u00a0\u202f", "Titre"));
    }

    @Test
    void acceptsEmptySearchAndMissingFields() {
        assertTrue(TextSearch.matches(null, (String) null));
        assertTrue(TextSearch.matches("   ", "Titre"));
        assertFalse(TextSearch.matches("Java", (String) null));
    }

    @Test
    void treatsSpecialCharactersLiterally() {
        assertTrue(TextSearch.matches("C++", "Conférence C++"));
        assertFalse(TextSearch.matches(".*", "Conférence C++"));
    }
}
