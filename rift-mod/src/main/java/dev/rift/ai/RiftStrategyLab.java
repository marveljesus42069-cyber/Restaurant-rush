package dev.rift.ai;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds 50 deterministic strategy genomes for every RIFT mode.
 * Candidates are actually trialled against live opponents; no synthetic win
 * claims are made. Once a mode has tested its 50 candidates, its best genome
 * is retained. AUTO fuses the specialist winners and its own learned profile.
 */
public final class RiftStrategyLab {
    public static final int CANDIDATES_PER_MODE = 50;
    public static final int TRIALS_PER_CANDIDATE = 3;
    private static final List<String> MODES = List.of(
            "auto", "sword", "axe", "mace", "crystal", "cart", "spear");
    private static final Map<String, ModeBoard> BOARDS = new HashMap<>();

    private RiftStrategyLab() {}

    public record Genome(int id, float aggression, float strafeScale,
                         float preferredRange, float jumpChance,
                         float predictionTicks, float comboTempo,
                         float explosiveSafety, float defenseBias) {
        Genome blend(Genome other, int newId) {
            return new Genome(newId,
                    (aggression + other.aggression) * 0.5F,
                    (strafeScale + other.strafeScale) * 0.5F,
                    (preferredRange + other.preferredRange) * 0.5F,
                    (jumpChance + other.jumpChance) * 0.5F,
                    (predictionTicks + other.predictionTicks) * 0.5F,
                    (comboTempo + other.comboTempo) * 0.5F,
                    (explosiveSafety + other.explosiveSafety) * 0.5F,
                    (defenseBias + other.defenseBias) * 0.5F);
        }
    }

    private static final class Result {
        final Genome genome;
        int fights;
        int wins;
        double score;
        Result(Genome genome) { this.genome = genome; }
        double average() { return fights == 0 ? Double.NEGATIVE_INFINITY : score / fights; }
    }

    private static final class ModeBoard {
        final List<Result> candidates;
        int nextCandidate;
        ModeBoard(String mode) {
            candidates = new ArrayList<>(CANDIDATES_PER_MODE);
            for (int i = 0; i < CANDIDATES_PER_MODE; i++)
                candidates.add(new Result(generate(mode, i)));
        }
    }

    private static synchronized ModeBoard board(String mode) {
        return BOARDS.computeIfAbsent(normalize(mode), ModeBoard::new);
    }

    private static String normalize(String mode) {
        return MODES.contains(mode) ? mode : "auto";
    }

    private static Genome generate(String mode, int i) {
        // Coprime strides spread 50 candidates through the parameter space
        // without cloning the same build with only a cosmetic name change.
        float a = ((i * 17) % 50) / 49.0F;
        float b = ((i * 23 + 7) % 50) / 49.0F;
        float c = ((i * 31 + 13) % 50) / 49.0F;
        float d = ((i * 37 + 19) % 50) / 49.0F;
        float aggression = 0.78F + a * 0.52F;
        float strafe = 0.72F + b * 0.72F;
        float range = 2.4F + c * 2.8F;
        float jump = 0.08F + d * 0.34F;
        float prediction = 1.5F + ((i * 11) % 50) / 49.0F * 4.5F;
        float tempo = 0.72F + ((i * 19 + 3) % 50) / 49.0F * 0.66F;
        float safety = 2.5F + ((i * 29 + 5) % 50) / 49.0F * 3.5F;
        float defense = 0.75F + ((i * 41 + 9) % 50) / 49.0F * 0.7F;

        switch (mode) {
            case "sword" -> { range *= 0.92F; tempo *= 1.08F; }
            case "axe" -> { range *= 1.08F; defense *= 1.12F; }
            case "mace" -> { range *= 1.35F; jump *= 1.18F; prediction *= 1.1F; }
            case "crystal" -> { safety *= 1.25F; defense *= 1.2F; }
            case "cart" -> { prediction *= 1.35F; safety *= 1.15F; }
            case "spear" -> { range *= 1.22F; prediction *= 1.18F; }
            default -> { }
        }
        return new Genome(i, aggression, strafe, range, jump,
                prediction, tempo, safety, defense);
    }

    /** Assigns each of the 50 candidates one live encounter before exploitation. */
    public static synchronized Genome beginEncounter(String mode) {
        ModeBoard board = board(mode);
        int index = Math.min(board.nextCandidate, CANDIDATES_PER_MODE - 1);
        if (board.nextCandidate >= CANDIDATES_PER_MODE) return best(mode);
        return board.candidates.get(index).genome;
    }

    /** Record only measurable match outcomes from a real Minecraft encounter. */
    public static synchronized void record(String mode, int candidateId,
                                            double damageDealt, double damageTaken,
                                            int ticksAlive, boolean won) {
        ModeBoard board = board(mode);
        if (candidateId < 0 || candidateId >= board.candidates.size()) return;
        Result result = board.candidates.get(candidateId);
        result.fights++;
        if (won) result.wins++;
        // Reward wins and meaningful damage; penalize damage taken and short lives.
        double score = (won ? 120.0 : 0.0)
                + Math.min(160.0, damageDealt) * 1.25
                - Math.min(160.0, damageTaken) * 1.65
                + Math.min(2400, ticksAlive) * 0.012;
        result.score += score;
        if (result.fights >= TRIALS_PER_CANDIDATE && board.nextCandidate == candidateId)
            board.nextCandidate = Math.min(CANDIDATES_PER_MODE, board.nextCandidate + 1);
    }

    public static synchronized Genome best(String mode) {
        ModeBoard board = board(mode);
        return board.candidates.stream()
                .filter(r -> r.fights >= TRIALS_PER_CANDIDATE)
                .max(Comparator.comparingDouble(Result::average))
                .map(r -> r.genome)
                .orElse(board.candidates.get(0).genome);
    }

    /**
     * AUTO's fused brain uses the strongest learned specialist for the current
     * matchup, blended with AUTO's own tournament winner.
     */
    public static synchronized Genome fusedFor(LivingEntity enemy, double distanceSquared, Genome autoCandidate) {
        String specialist = "sword";
        if (enemy.isBlocking()) specialist = "axe";
        else if (!enemy.onGround() || enemy.getArmorValue() >= 12) specialist = "mace";
        else if (distanceSquared > 64.0 && distanceSquared < 625.0) specialist = "cart";
        else if (distanceSquared > 25.0 && distanceSquared <= 64.0) specialist = "spear";
        else if (enemy.getMainHandItem().is(Items.MACE)) specialist = "crystal";
        return (autoCandidate == null ? best("auto") : autoCandidate).blend(best(specialist), -1);
    }

    public static synchronized String report() {
        StringBuilder out = new StringBuilder("RIFT strategy tournament (50 candidates per mode):");
        for (String mode : MODES) {
            ModeBoard b = board(mode);
            Result winner = b.candidates.stream().filter(r -> r.fights > 0)
                    .max(Comparator.comparingDouble(Result::average)).orElse(null);
            long completed = b.candidates.stream().filter(r -> r.fights >= TRIALS_PER_CANDIDATE).count();
            out.append("\\n").append(mode).append(": ")
                    .append(completed).append("/50 candidates completed");
            if (b.nextCandidate < CANDIDATES_PER_MODE)
                out.append(" (candidate #").append(b.nextCandidate + 1).append(": ")
                        .append(b.candidates.get(b.nextCandidate).fights).append("/3 trials)");
            if (winner != null)
                out.append(", leader #").append(winner.genome.id() + 1)
                        .append(" (").append(winner.wins).append(" wins / ")
                        .append(winner.fights).append(" fights)");
        }
        return out.toString();
    }
}
