package com.blib.api.client.animation.v1.command.sequence;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.AzTarget;

/**
 * Plays an {@link AzSequence} on one track and fires its timed events from {@link #tick}. Commands run client-side,
 * so {@link #forEntity}/{@link #forBlockEntity} players belong on the client; for server gameplay timing use an
 * {@link #eventsOnly} player with the same sequence. Calling {@code play} from a listener cancels the old events.
 *
 * @param <T> the animatable type the commands are sent for
 */
public final class AzSequencePlayer<T> {

    private final String trackName;

    private final Consumer<AzCommand<T>> dispatcher;

    private final AzSequenceEventListener listener;

    private @Nullable AzSequence current;

    private int elapsedTicks;

    private int nextEventIndex;

    private int generation;

    /** Places stage-anchored events; see {@link #withTiming}. */
    private AzSequenceTiming timing = AzSequenceTiming.DEFAULT;

    /** The current sequence's events with their due ticks, in firing order. */
    private List<AzSequenceTimeline.ScheduledEvent> schedule = List.of();

    private @Nullable AzSequence cachedSequence;

    private @Nullable AzSequenceTiming cachedTiming;

    private @Nullable AzSequenceTimeline cachedTimeline;

    /** Sequences already warned about, so a skipped event is logged once, not every play. */
    private static final java.util.Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private AzSequencePlayer(String trackName, Consumer<AzCommand<T>> dispatcher, AzSequenceEventListener listener) {
        this.trackName = Objects.requireNonNull(trackName, "trackName");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    /**
     * @param entity    the entity whose animator plays the sequence
     * @param trackName the track to play it on
     * @param listener  receives the events
     * @param <E>       the entity type
     * @return a player that sends its commands for that entity
     */
    public static <E extends Entity> AzSequencePlayer<E> forEntity(
        E entity,
        String trackName,
        AzSequenceEventListener listener
    ) {
        Objects.requireNonNull(entity, "entity");
        return new AzSequencePlayer<>(trackName, command -> command.dispatchForEntity(entity), listener);
    }

    /**
     * @param blockEntity the block entity whose animator plays the sequence
     * @param trackName   the track to play it on
     * @param listener    receives the events
     * @param <B>         the block entity type
     * @return a player that sends its commands for that block entity
     */
    public static <B extends BlockEntity> AzSequencePlayer<B> forBlockEntity(
        B blockEntity,
        String trackName,
        AzSequenceEventListener listener
    ) {
        Objects.requireNonNull(blockEntity, "blockEntity");
        return new AzSequencePlayer<>(trackName, command -> command.dispatchForBlockEntity(blockEntity), listener);
    }

    /**
     * @param trackName  the track to play it on
     * @param dispatcher sends the commands
     * @param listener   receives the events
     * @param <T>        the animatable type
     * @return a player with a custom dispatcher
     */
    public static <T> AzSequencePlayer<T> of(
        String trackName,
        Consumer<AzCommand<T>> dispatcher,
        AzSequenceEventListener listener
    ) {
        return new AzSequencePlayer<>(trackName, dispatcher, listener);
    }

    /**
     * @param listener receives the events
     * @param <T>      the animatable type (unused - nothing is sent)
     * @return a player that only keeps the event clock, for server-side gameplay timing
     */
    public static <T> AzSequencePlayer<T> eventsOnly(AzSequenceEventListener listener) {
        return new AzSequencePlayer<>("events_only", command -> {}, listener);
    }

    /**
     * Cancels the track, plays the sequence from its first stage and restarts the event clock.
     *
     * @param sequence the sequence to play
     */
    public void play(AzSequence sequence) {
        Objects.requireNonNull(sequence, "sequence");

        var target = AzTarget.track(trackName);
        dispatcher.accept(AzCommand.<T>builder().cancel(target).playSequence(target, sequence).build());

        this.current = sequence;
        this.schedule = sequence.hasEvents() ? timelineFor(sequence).events() : List.of();
        this.elapsedTicks = 0;
        this.nextEventIndex = 0;
        this.generation++;

        fireDueEvents();
    }

    /**
     * The timing used to place stage-anchored events ({@code eventAt},
     * {@code eventOnStart}, {@code eventOnEnd}): animation lengths and the track's speed, transition and so on. On the
     * server, give it the lengths: {@code AzSequenceTiming.builder().length("windup", 20).build()}. On the client,
     * {@code track.sequenceTiming()} reads them from the animation file. Plain tick events need no timing. Takes effect
     * from the next {@link #play}.
     *
     * @param timing the timing
     * @return this player
     */
    public AzSequencePlayer<T> withTiming(AzSequenceTiming timing) {
        this.timing = Objects.requireNonNull(timing, "timing");
        return this;
    }

    /** @return the timing used to place stage-anchored events */
    public AzSequenceTiming timing() {
        return timing;
    }

    /** @return when each stage and event of the current sequence happens, or {@code null} when nothing is playing */
    public @Nullable AzSequenceTimeline timeline() {
        return current == null ? null : timelineFor(current);
    }

    private AzSequenceTimeline timelineFor(AzSequence sequence) {
        if (cachedTimeline != null && cachedSequence == sequence && cachedTiming == timing) {
            return cachedTimeline;
        }

        var timeline = AzSequenceTimeline.compute(sequence, timing);

        if (!timeline.skipped().isEmpty() && WARNED.add(sequence.toString())) {
            for (var skipped : timeline.skipped()) {
                com.blib.mod.BLib.LOGGER.warn(
                    "Sequence event '{}' in {} on track '{}' will not fire: {}",
                    skipped.event().name(),
                    sequence,
                    trackName,
                    skipped.reason()
                );
            }
        }

        this.cachedSequence = sequence;
        this.cachedTiming = timing;
        this.cachedTimeline = timeline;
        return timeline;
    }

    /** Cancels the track and forgets the sequence; no further events fire. */
    public void cancel() {
        if (current == null) {
            return;
        }

        dispatcher.accept(AzCommand.<T>builder().cancel(AzTarget.track(trackName)).build());
        clear();
    }

    /** Forgets the sequence without sending anything; no further events fire. */
    public void clear() {
        this.current = null;
        this.schedule = List.of();
        this.elapsedTicks = 0;
        this.nextEventIndex = 0;
        this.generation++;
    }

    /** Advances the event clock by one tick and fires any events now due. Call once per game tick. */
    public void tick() {
        if (current == null) {
            return;
        }

        elapsedTicks++;
        fireDueEvents();
    }

    private void fireDueEvents() {
        var sequence = current;

        if (sequence == null) {
            return;
        }

        var events = schedule;
        var startGeneration = generation;

        while (generation == startGeneration && nextEventIndex < events.size()) {
            var scheduled = events.get(nextEventIndex);

            // Fractional due ticks fire on the first whole tick at or after them, never early.
            if (scheduled.tick() > elapsedTicks + 1.0E-6) {
                break;
            }

            nextEventIndex++;
            listener.onEvent(sequence, scheduled.event());
        }
    }

    /** @return the sequence playing, or null */
    public @Nullable AzSequence current() {
        return current;
    }

    /**
     * @param sequence a sequence to compare
     * @return whether that sequence is the one playing
     */
    public boolean isCurrent(AzSequence sequence) {
        return current != null && current.equals(sequence);
    }

    /** @return whether events are still to fire */
    public boolean hasPendingEvents() {
        return current != null && nextEventIndex < schedule.size();
    }

    /** @return ticks since the sequence started */
    public int elapsedTicks() {
        return elapsedTicks;
    }

    /** @return the track it plays on */
    public String trackName() {
        return trackName;
    }
}
