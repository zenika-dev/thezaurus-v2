package com.zenika.thezaurus.migration;

import com.zenika.thezaurus.repository.ConferenceRepository;
import com.zenika.thezaurus.repository.TalkFormatRepository;
import com.zenika.thezaurus.repository.TalkRepository;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.concurrent.ExecutionException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Migrations de données jouées au démarrage, avant que l'application ne serve du trafic.
 * Chaque migration est idempotente : elle s'exécute sans effet une fois les données à jour.
 * En cas d'échec, l'application ne démarre pas — la révision précédente continue de servir.
 * Classe temporaire : à supprimer une fois la migration constatée en production (log "0 migré"
 * ou compteur retombé à zéro sur un redémarrage).
 */
@ApplicationScoped
public class LegacyDataMigration {

    @Inject
    Logger logger;

    @Inject
    TalkRepository talkRepository;

    @Inject
    ConferenceRepository conferenceRepository;

    @Inject
    TalkFormatRepository talkFormats;

    /**
     * Désactivé en profil test : les tests n'ont pas de Firestore (tout est mocké) et
     * l'instanciation du client au démarrage ferait échouer le boot de Quarkus.
     */
    @ConfigProperty(name = "thezaurus.migrations.startup", defaultValue = "true")
    boolean enabled;

    void onStart(@Observes StartupEvent event) throws ExecutionException, InterruptedException {
        if (!enabled) {
            return;
        }
        talkFormats.initialize();
        int migratedTalks = talkRepository.migrateLegacyConferences();
        if (migratedTalks > 0) {
            logger.infov("Migration des conférences de talks : {0} talk(s)", migratedTalks);
        }
        int migratedReminders = talkRepository.migrateFeedbackReminderSent();
        if (migratedReminders > 0) {
            logger.infov(
                    "Migration feedback reminder : {0} talk(s) initialisé(s) avec feedbackReminderSent=false",
                    migratedReminders);
        }
        int migratedStatistics = conferenceRepository.migrateStatistics();
        logger.infov("Migration des compteurs de conférences : {0} conférence(s)", migratedStatistics);
    }
}
