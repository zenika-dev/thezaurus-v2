package com.zenika.thezaurus.slack.command;

import static com.slack.api.model.block.Blocks.*;
import static com.slack.api.model.block.composition.BlockCompositions.*;
import static com.slack.api.model.block.element.BlockElements.*;
import static com.slack.api.model.view.Views.*;

import com.slack.api.app_backend.interactive_components.response.Option;
import com.slack.api.bolt.App;
import com.slack.api.bolt.context.builtin.ActionContext;
import com.slack.api.bolt.context.builtin.BlockSuggestionContext;
import com.slack.api.bolt.context.builtin.SlashCommandContext;
import com.slack.api.bolt.context.builtin.ViewSubmissionContext;
import com.slack.api.bolt.request.builtin.BlockActionRequest;
import com.slack.api.bolt.request.builtin.BlockSuggestionRequest;
import com.slack.api.bolt.request.builtin.SlashCommandRequest;
import com.slack.api.bolt.request.builtin.ViewSubmissionRequest;
import com.slack.api.bolt.response.Response;
import com.slack.api.methods.SlackApiException;
import com.slack.api.methods.response.users.UsersInfoResponse;
import com.slack.api.model.block.InputBlock;
import com.slack.api.model.block.composition.OptionObject;
import com.slack.api.model.view.View;
import com.slack.api.model.view.ViewState;
import com.zenika.thezaurus.model.Conference;
import com.zenika.thezaurus.model.ConferencePeriod;
import com.zenika.thezaurus.model.Office;
import com.zenika.thezaurus.model.Talk;
import com.zenika.thezaurus.model.TalkStatus;
import com.zenika.thezaurus.model.User;
import com.zenika.thezaurus.model.Visibility;
import com.zenika.thezaurus.repository.TalkFormatRepository;
import com.zenika.thezaurus.service.ConferenceService;
import com.zenika.thezaurus.service.TalkService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;
import org.jspecify.annotations.NonNull;

@ApplicationScoped
public class TalkCommand implements SlackCommand {

    public static final String TALK_COMMAND = "/talk";

    private enum Field {
        TITLE("title_block", "title_input"),
        SPEAKERS("speakers_block", "speakers_input"),
        OFFICE("office_block", "office_input"),
        DESCRIPTION("description_block", "description_input"),
        STATUS("status_block", "status_input"),
        VISIBILITY("visibility_block", "visibility_input"),
        CONFERENCE("conference_block", "conference_input"),
        DATE("date_block", "date_input"),
        KNOWN_CONFERENCE("known_conference_block", "known_conference_input"),
        FORMAT("talk_format_block", "talk_format_input");

        final String blockId;
        final String actionId;

        Field(String blockId, String actionId) {
            this.blockId = blockId;
            this.actionId = actionId;
        }
    }

    private record FormValues(Map<String, Map<String, ViewState.Value>> values) {
        private ViewState.Value valueOf(Field field) {
            return values.getOrDefault(field.blockId, Map.of()).get(field.actionId);
        }

        String text(Field field) {
            var value = valueOf(field);
            return value == null ? null : value.getValue();
        }

        String selectedOption(Field field) {
            return selected(valueOf(field));
        }

        String formatBlockId() {
            return values.keySet().stream()
                    .filter(key -> key.startsWith(Field.FORMAT.blockId))
                    .findFirst()
                    .orElse(Field.FORMAT.blockId);
        }

        String format() {
            return selected(values.getOrDefault(formatBlockId(), Map.of()).get(Field.FORMAT.actionId));
        }

        private static String selected(ViewState.Value value) {
            return value == null || value.getSelectedOption() == null
                    ? null
                    : value.getSelectedOption().getValue();
        }

        List<String> selectedUsers(Field field) {
            return valueOf(field).getSelectedUsers();
        }

        String selectedDate(Field field) {
            return valueOf(field).getSelectedDate();
        }
    }

    @Inject
    Logger logger;

    @Inject
    TalkService service;

    @Inject
    TalkFormatRepository formats;

    @Inject
    ConferenceService conferences;

    @Inject
    com.zenika.thezaurus.repository.UserRepository userRepository;

    public void register(App app) {
        app.command(TALK_COMMAND, this::command);
        app.viewSubmission("talk-submission-modal", this::talkSubmission);
        app.blockSuggestion(
                Field.KNOWN_CONFERENCE.actionId,
                (request, context) -> handleInteraction(
                        () -> conferenceOptions(request, context),
                        () -> context.ack(response -> response.options(List.of()))));
        app.blockSuggestion(
                Field.FORMAT.actionId,
                (request, context) -> handleInteraction(
                        () -> formatOptions(request, context),
                        () -> context.ack(response -> response.options(List.of()))));
        app.blockAction(
                Field.KNOWN_CONFERENCE.actionId,
                (request, context) -> handleInteraction(() -> conferenceChanged(request, context), context::ack));
    }

    @FunctionalInterface
    private interface Interaction {
        Response run() throws ExecutionException, InterruptedException, SlackApiException, IOException;
    }

    private Response handleInteraction(Interaction interaction, java.util.function.Supplier<Response> fallback) {
        try {
            return interaction.run();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            logger.warn("Interaction Slack interrompue.", exception);
        } catch (ExecutionException | SlackApiException | IOException exception) {
            logger.error("Impossible de charger les choix du formulaire Slack.", exception);
        }
        return fallback.get();
    }

    public Response command(SlashCommandRequest request, SlashCommandContext context)
            throws SlackApiException, IOException {
        String triggerId = request.getPayload().getTriggerId();

        View modalView = view(v -> v.type("modal")
                .callbackId("talk-submission-modal")
                .title(viewTitle(t -> t.type("plain_text").text("Créer un Talk")))
                .submit(viewSubmit(s -> s.type("plain_text").text("Soumettre")))
                .close(viewClose(c -> c.type("plain_text").text("Annuler")))
                .blocks(asBlocks(
                        titleBlock(),
                        speakersBlock(),
                        officeBlock(),
                        descriptionBlock(),
                        statusBlock(),
                        visibilityBlock(),
                        knownConferenceBlock(),
                        conferenceBlock(),
                        formatBlock(Field.FORMAT.blockId, false),
                        dateBlock())));

        context.client().viewsOpen(r -> r.triggerId(triggerId).view(modalView));

        return context.ack();
    }

    private InputBlock titleBlock() {
        return input(i -> i.blockId(Field.TITLE.blockId)
                .element(plainTextInput(
                        ti -> ti.actionId(Field.TITLE.actionId).placeholder(plainText("Le titre de votre talk"))))
                .label(plainText("Titre")));
    }

    private InputBlock speakersBlock() {
        return input(i -> i.blockId(Field.SPEAKERS.blockId)
                .element(multiUsersSelect(
                        mu -> mu.actionId(Field.SPEAKERS.actionId).placeholder(plainText("Sélectionnez les speakers"))))
                .label(plainText("Speakers")));
    }

    private InputBlock officeBlock() {
        return input(i -> i.blockId(Field.OFFICE.blockId)
                .element(staticSelect(s -> s.actionId(Field.OFFICE.actionId)
                        .placeholder(plainText("Choisir une agence"))
                        .options(Arrays.stream(Office.values())
                                .map(office -> option(plainText(office.label()), office.value()))
                                .toList())))
                .label(plainText("Agence")));
    }

    private InputBlock descriptionBlock() {
        return input(i -> i.blockId(Field.DESCRIPTION.blockId)
                .element(plainTextInput(ti -> ti.actionId(Field.DESCRIPTION.actionId)
                        .multiline(true)
                        .placeholder(plainText("De quoi allez-vous parler ?"))))
                .label(plainText("Abstract / Description")));
    }

    private InputBlock statusBlock() {
        return input(i -> i.blockId(Field.STATUS.blockId)
                .element(staticSelect(s -> s.actionId(Field.STATUS.actionId)
                        .placeholder(plainText("Choisir un statut"))
                        .options(asOptions(statusOptions()))))
                .label(plainText("Statut")));
    }

    private OptionObject[] statusOptions() {
        return Arrays.stream(TalkStatus.values())
                .map(status -> option(plainText(capitalize(status.name())), status.name()))
                .toArray(OptionObject[]::new);
    }

    private static String capitalize(String value) {
        return value.charAt(0) + value.substring(1).toLowerCase();
    }

    private InputBlock visibilityBlock() {
        return input(i -> i.blockId(Field.VISIBILITY.blockId)
                .element(radioButtons(r -> r.actionId(Field.VISIBILITY.actionId)
                        .options(asOptions(
                                option(plainText("Public 🌍"), "PUBLIC"), option(plainText("Privé 🔒"), "PRIVATE")))))
                .label(plainText("Visibilité")));
    }

    private InputBlock knownConferenceBlock() {
        return input(i -> i.blockId(Field.KNOWN_CONFERENCE.blockId)
                .optional(true)
                .dispatchAction(true)
                .element(externalSelect(s -> s.actionId(Field.KNOWN_CONFERENCE.actionId)
                        .minQueryLength(0)
                        .placeholder(plainText("Rechercher une conférence"))))
                .label(plainText("Conférence référencée")));
    }

    private InputBlock formatBlock(String blockId, boolean cleared) {
        return input(i -> i.blockId(blockId)
                .element(externalSelect(s -> s.actionId(Field.FORMAT.actionId)
                        .minQueryLength(0)
                        .placeholder(plainText("Choisir un format"))))
                .label(plainText("Format"))
                .hint(cleared ? plainText("Le format précédent n’est pas accepté par cette conférence.") : null));
    }

    private Response conferenceOptions(BlockSuggestionRequest request, BlockSuggestionContext context)
            throws ExecutionException, InterruptedException {
        var query = searchText(request.getPayload().getValue());
        var options = conferences.findAll().stream()
                .filter(conference -> searchText(conference.getName()).contains(query))
                .limit(100)
                .map(conference -> new Option(plainText(limitLabel(conference.getName())), conference.getId()))
                .toList();
        return context.ack(response -> response.options(options));
    }

    private Response formatOptions(BlockSuggestionRequest request, BlockSuggestionContext context)
            throws ExecutionException, InterruptedException {
        var payload = request.getPayload();
        var view = payload.getView();
        String conferenceId = view == null ? null : view.getPrivateMetadata();
        var query = searchText(payload.getValue());
        var options = eligibleFormats(conferenceId).stream()
                .filter(format -> searchText(format.label()).contains(query))
                .limit(100)
                .map(format -> new Option(plainText(format.label()), format.id()))
                .toList();
        return context.ack(response -> response.options(options));
    }

    private List<com.zenika.thezaurus.model.TalkFormat> eligibleFormats(String conferenceId)
            throws ExecutionException, InterruptedException {
        var conference = conferenceId == null || conferenceId.isBlank() ? null : conferences.findById(conferenceId);
        return TalkFormatRepository.eligible(
                formats.findAll(), conference == null ? List.of() : conference.acceptedFormatIds());
    }

    private Response conferenceChanged(BlockActionRequest request, ActionContext context)
            throws ExecutionException, InterruptedException, SlackApiException, IOException {
        var payload = request.getPayload();
        var view = payload.getView();
        var action = payload.getActions().getFirst();
        String conferenceId = action.getSelectedOption() == null
                ? ""
                : action.getSelectedOption().getValue();
        ViewState state = payload.getState() != null ? payload.getState() : view.getState();
        var values = new FormValues(state == null || state.getValues() == null ? Map.of() : state.getValues());
        String format = values.format();
        boolean clear = format != null && eligibleFormats(conferenceId).stream().noneMatch(f -> f.id().equals(format));
        var blocks = view.getBlocks().stream()
                .map(block -> clear
                                && block instanceof InputBlock input
                                && input.getBlockId().startsWith(Field.FORMAT.blockId)
                        ? formatBlock(Field.FORMAT.blockId + "-" + UUID.randomUUID(), true)
                        : block)
                .toList();
        var updated = view(v -> v.type("modal")
                .callbackId(view.getCallbackId())
                .title(view.getTitle())
                .submit(view.getSubmit())
                .close(view.getClose())
                .blocks(blocks)
                .privateMetadata(conferenceId));
        var result = context.client()
                .viewsUpdate(update ->
                        update.viewId(view.getId()).hash(view.getHash()).view(updated));
        if (!result.isOk()) logger.warnf("Impossible d’actualiser le formulaire Talk Slack : %s", result.getError());
        return context.ack();
    }

    private static String searchText(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static String limitLabel(String label) {
        return label.substring(0, Math.min(75, label.length()));
    }

    private InputBlock conferenceBlock() {
        return input(i -> i.blockId(Field.CONFERENCE.blockId)
                .optional(true)
                .element(plainTextInput(ti -> ti.actionId(Field.CONFERENCE.actionId)
                        .placeholder(plainText("Ex: Devoxx France, Sunny Tech..."))))
                .label(plainText("Nom libre si la conférence est absente")));
    }

    private InputBlock dateBlock() {
        return input(i -> i.blockId(Field.DATE.blockId)
                .optional(true)
                .element(datePicker(
                        dp -> dp.actionId(Field.DATE.actionId).placeholder(plainText("Sélectionner une date"))))
                .label(plainText("Date")));
    }

    Response talkSubmission(ViewSubmissionRequest req, ViewSubmissionContext ctx) {
        logger.info(req.getPayload());
        FormValues form = new FormValues(req.getPayload().getView().getState().getValues());

        String title = form.text(Field.TITLE);
        String description = form.text(Field.DESCRIPTION);
        String office = form.selectedOption(Field.OFFICE);
        TalkStatus status = TalkStatus.valueOf(form.selectedOption(Field.STATUS));
        Visibility visibility = Visibility.valueOf(form.selectedOption(Field.VISIBILITY));
        String conferenceName = form.text(Field.CONFERENCE);
        String conferenceId = form.selectedOption(Field.KNOWN_CONFERENCE);
        String format = form.format();
        if (format == null) {
            return ctx.ackWithErrors(Map.of(form.formatBlockId(), "Choisissez un format de talk."));
        }
        String conferenceDate = form.selectedDate(Field.DATE);

        List<String> speakerIds = form.selectedUsers(Field.SPEAKERS);
        if (speakerIds == null || speakerIds.isEmpty()) {
            String submitterId = req.getPayload().getUser() != null
                    ? req.getPayload().getUser().getId()
                    : null;
            if (submitterId != null && !submitterId.isBlank()) {
                speakerIds = List.of(submitterId);
            }
        }
        List<User> speakers = getSpeakers(ctx, speakerIds);

        Talk talk = new Talk(title, description, speakers, office, status, visibility).withFormat(format);
        if (conferenceDate != null && !conferenceDate.isBlank()) {
            talk = talk.withDate(conferenceDate);
        }
        if (conferenceId != null || (conferenceName != null && !conferenceName.isBlank()) || conferenceDate != null) {
            talk = talk.withConference(
                    new Conference(conferenceId, conferenceName, ConferencePeriod.singleDay(conferenceDate)));
        }

        try {
            service.create(talk);
        } catch (WebApplicationException e) {
            String blockId = e.getResponse().getStatus() == 409 ? Field.KNOWN_CONFERENCE.blockId : form.formatBlockId();
            return ctx.ackWithErrors(Map.of(blockId, e.getMessage()));
        } catch (ExecutionException e) {
            logger.error("Slack talk creation failed", e);
            return ctx.ackWithErrors(Map.of(form.formatBlockId(), "Impossible d’enregistrer le talk. Réessayez."));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ctx.ackWithErrors(Map.of(form.formatBlockId(), "L’enregistrement a été interrompu."));
        }

        return ctx.ack();
    }

    private @NonNull List<User> getSpeakers(ViewSubmissionContext ctx, List<String> speakerIds) {

        return speakerIds.stream().map(userId -> getSpeaker(ctx, userId)).collect(Collectors.toList());
    }

    /**
     * Résout le speaker sélectionné dans Slack.
     * Le slackUserId est enregistré dans la collection users, tandis que le speaker embarqué
     * dans le talk conserve uniquement son nom et son email, comme pour les talks créés via l'UI.
     */
    private User getSpeaker(ViewSubmissionContext ctx, String userId) {
        logger.debugf("[TalkCommand] Résolution du speaker Slack pour userId: %s", userId);
        String name = null;
        String email = null;
        try {
            UsersInfoResponse userInfo = ctx.client().usersInfo(r -> r.user(userId));
            logger.debugf(
                    "[TalkCommand] Slack usersInfo pour %s : isOk=%s, error=%s, warning=%s, needed=%s",
                    userId, userInfo.isOk(), userInfo.getError(), userInfo.getWarning(), userInfo.getNeeded());

            if (userInfo.isOk() && userInfo.getUser() != null) {
                name = userInfo.getUser().getRealName();
                if (name == null || name.isBlank()) {
                    name = userInfo.getUser().getName();
                }
                var profile = userInfo.getUser().getProfile();
                logger.debugf(
                        "[TalkCommand] Slack user details: realName=%s, name=%s, profile=%s",
                        userInfo.getUser().getRealName(),
                        userInfo.getUser().getName(),
                        profile != null
                                ? ("email=" + profile.getEmail() + ", displayName=" + profile.getDisplayName())
                                : "null");
                if (profile != null) {
                    email = profile.getEmail();
                }
            } else {
                logger.errorf(
                        "[TalkCommand] Impossible de récupérer l'utilisateur Slack %s : %s",
                        userId, userInfo != null ? userInfo.getError() : "réponse nulle");
            }
        } catch (IOException | SlackApiException e) {
            logger.errorf(e, "[TalkCommand] Erreur d'appel API Slack pour l'utilisateur %s", userId);
        }

        // 1. Si l'email n'a pas pu être récupéré depuis Slack, on tente de le trouver via le slackUserId en base
        if (email == null || email.isBlank()) {
            try {
                User existingUser = userRepository.findBySlackUserId(userId);
                if (existingUser != null) {
                    email = existingUser.email();
                    logger.infof(
                            "[TalkCommand] Utilisateur trouvé en base via slackUserId %s : email=%s, name=%s",
                            userId, email, existingUser.name());
                    if (name == null || name.isBlank()) {
                        name = existingUser.name();
                    }
                } else {
                    logger.infof("[TalkCommand] Aucun utilisateur trouvé en base avec slackUserId=%s", userId);
                }
            } catch (ExecutionException | InterruptedException e) {
                logger.errorf(e, "[TalkCommand] Erreur lors de la recherche par slackUserId %s", userId);
            }
        }

        if (name == null || name.isBlank()) {
            name = "Utilisateur Inconnu (" + userId + ")";
        }

        // 2. Si on a l'email, on synchronise le slackUserId dans la collection users par recherche sur l'email
        if (email != null && !email.isBlank()) {
            try {
                User userInDb = userRepository.findByEmail(email);
                if (userInDb != null) {
                    if (userInDb.slackUserId() == null
                            || !userInDb.slackUserId().equals(userId)) {
                        logger.infof(
                                "[TalkCommand] Mise à jour du slackUserId=%s pour l'utilisateur trouvé par email %s",
                                userId, email);
                        userRepository.updateSlackUserId(email, userId);
                    }
                } else {
                    logger.infof(
                            "[TalkCommand] Création de l'utilisateur %s (%s) avec slackUserId=%s", name, email, userId);
                    userRepository.create(User.builder()
                            .name(name)
                            .email(email)
                            .slackUserId(userId)
                            .build());
                }
            } catch (ExecutionException | InterruptedException e) {
                logger.errorf(e, "[TalkCommand] Erreur lors de la mise à jour du slackUserId pour %s", email);
            }
        } else {
            logger.warnf(
                    "[TalkCommand] Impossible de déterminer l'email pour le speaker Slack %s (%s). Le speaker sera enregistré sans email.",
                    userId, name);
        }

        logger.infof("[TalkCommand] Speaker final pour le talk : name='%s', email='%s'", name, email);
        return User.builder().name(name).email(email).build();
    }
}
