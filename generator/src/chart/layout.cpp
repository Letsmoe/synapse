#include "chart/layout.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdlib>
#include <functional>
#include <limits>
#include <numbers>
#include <optional>
#include <utility>
#include <vector>

#include "chart/mathHelpers.hpp"

namespace synapse {

namespace {

// Notes are drawn at x * screenWidth with a fixed pixel radius, so on the
// narrowest screen the game targets a note body spans about MIN_NOTE_GAP of the
// playfield. The margins keep a note body fully on screen.
constexpr double PLAYFIELD_MIN_X = 0.08;
constexpr double PLAYFIELD_MAX_X = 0.92;
constexpr double CENTRE_X = 0.5;
// Half-widths of what gets drawn, as a share of the playfield. Two things
// clear each other once they are the sum of their half-widths apart, so two
// note bodies need a full body between them and a hold tail, being a narrow
// slab, needs much less.
constexpr double NOTE_HALF_WIDTH = 0.1;
constexpr double HOLD_TAIL_HALF_WIDTH = 0.03;
// Drag nodes are drawn smaller than a tap, so they clear their neighbours at a
// smaller distance. Nodes of the same drag are one gesture and are exempt from
// each other.
constexpr double CHAIN_HALF_WIDTH = NOTE_HALF_WIDTH * 0.62;

// A note body and its shadow stand about this tall, as a share of the
// playfield. Two notes closer than this vertically need horizontal clearance;
// in between, the two bodies trace an ellipse, which is what requiredGap solves.
constexpr double NOTE_HEIGHT = 0.17;

// Seconds a note is on screen around its own hit time. Two notes further apart
// than this never share the screen, so they may sit at the same height.
constexpr double CO_VISIBLE_SEC = 1.3;

// When no patterned position is clear, positions are tried outwards from the
// preferred one in these steps.
constexpr double NUDGE_STEP = 0.04;
constexpr int NUDGE_STEPS = 20;

// Which hand plays which register holds for a four-bar phrase, then the hands
// swap. Swapping every bar would put the end of one bar and the start of the
// next, which share the strip of screen around their page turn, on the same side.
constexpr int SLOTS_PER_PHRASE = SLOTS_PER_BEAT * 16;

// Each hand keeps to its own half of the screen, short of the centre line, so
// a glance tells the player which hand a note is for.
constexpr double LEFT_REACH_MAX_X = 0.44;
constexpr double RIGHT_REACH_MIN_X = 0.56;

// A hand's notes come in clusters: a short column or stair in one spot, then
// the next cluster somewhere else in the same half. The spot cycles through
// these anchors, given for the left hand and mirrored for the right.
constexpr double CLUSTER_ANCHORS[] = {0.3, 0.16, 0.38, 0.22, 0.34, 0.12};
constexpr int CLUSTER_ANCHOR_COUNT = 6;
constexpr int CLUSTER_MAX_NOTES = 4;
// A hand resting longer than this starts a new cluster, except under a
// build-up, whose column or ladder carries on across longer rests.
constexpr int CLUSTER_GAP_SLOTS = SLOTS_PER_BEAT;
constexpr int BUILD_UP_GAP_SLOTS = SLOTS_PER_BEAT * 2;
// A stair steps this far between notes a note's height apart; closer notes
// step just far enough to clear each other.
constexpr double STAIR_STEP = 0.07;
constexpr double STAIR_MARGIN = 0.01;

// Music repeats itself in half bars, and so does the chart: a half bar whose
// single notes mostly fall where an earlier one's did takes that half bar's
// shape again, as it was, mirrored onto the other hands, moved along their
// halves, or both, by turns. A shape whose hand's notes sit in the outer part
// of its half moves inwards, else outwards.
constexpr int MOTIF_SLOTS = SLOTS_PER_BEAT * 2;
constexpr size_t MOTIF_MIN_NOTES = 2;
constexpr double MOTIF_MIN_SHARED = 0.6;
constexpr double MOTIF_SHIFT = 0.1;
constexpr double HAND_MIDDLE_X = 0.26;

enum class MotifTransform { Same, Mirror, Shift, MirrorShift };

constexpr MotifTransform MOTIF_TRANSFORMS[] = {
    MotifTransform::Same,
    MotifTransform::Mirror,
    MotifTransform::Shift,
    MotifTransform::MirrorShift,
};
constexpr int MOTIF_TRANSFORM_COUNT = 4;

// The furthest a cluster ever steps: the sidestep that clears a note level
// with the last. A repeated note further than this from its hand's last note
// would break the cluster that hand is playing.
constexpr double MAX_CLUSTER_STEP = 2 * NOTE_HALF_WIDTH + STAIR_MARGIN;

// A hold this long sits at the edge of its side, out of the way of the hand
// that keeps tapping.
constexpr int LONG_HOLD_SLOTS = SLOTS_PER_BEAT * 2;
constexpr double LEFT_EDGE_X = 0.12;
constexpr double RIGHT_EDGE_X = 0.88;

// Chords are mirrored about the centre line. These are half the distance
// between the outer members, preferred first: a snare pair close in the middle,
// a kick pair wide.
const std::vector<double> LOW_PAIR_HALF_GAPS = {0.3, 0.2, 0.38, 0.12};
const std::vector<double> MID_PAIR_HALF_GAPS = {0.12, 0.22, 0.32, 0.38};
const std::vector<double> HIGH_PAIR_HALF_GAPS = {0.22, 0.32, 0.12, 0.38};
const std::vector<double> HELD_PAIR_HALF_GAPS = {0.38, 0.3, 0.22};
const std::vector<double> TRIPLE_HALF_GAPS = {0.22, 0.3, 0.38};
// Where a chord level with another on screen finds every width taken, which
// two pages turning fast can bring about, it spreads to the playfield's edges.
constexpr double WIDEST_HALF_GAP = CENTRE_X - PLAYFIELD_MIN_X;

// Where a right-hand drag runs: its line, how far each shape strays from it, and where it may move to.
struct Lane {
    double centre;
    double bulge;
    double curveBulge;
    double slideStep;
    std::vector<double> shifts;
};

// A right-hand drag runs along its lane; a left-hand one is mirrored. A drag
// blocked on its line tries moving towards the centre, then towards the edge.
// A lone drag in a loud passage may take the wide lane across the whole
// playfield; two drags at once keep to the outer lanes, clear of each other.
const Lane HAND_LANE{0.72, 0.16, 0.14, 0.1, {0, -0.1, 0.06}};
const Lane WIDE_LANE{0.5, 0.3, 0.26, 0.15, {0, -0.1, 0.06}};
const Lane PAIR_LANE{0.74, 0.12, 0.1, 0.08, {0, 0.06}};
// A drag with this many trailing nodes is a sweep; fewer make a slide.
constexpr size_t SWEEP_MIN_TRAILING_NODES = 3;
// A drag lasting this share of a page or more bows out across each page it
// crosses, the other way on every page, so its run down one page and back up
// the next draws an oval rather than doubling back over itself. The trail is
// drawn straight from node to node, so a page's arc shows only with a node
// near the page's middle and one either side of it.
constexpr double PAGE_SWEEP_MIN_PAGES = 0.5;
constexpr size_t PAGE_SWEEP_MIN_NODES_PER_PAGE = 3;
constexpr double PAGE_MIDDLE_FROM = 0.3;
constexpr double PAGE_MIDDLE_TO = 0.7;

// How a page-long sweep strays from its line down each page.
enum class SweepFamily { Arc, Wave, Zigzag };

// Sections take turns at the shape their sweeps bow in, each song starting
// from its own.
constexpr SweepFamily SWEEP_FAMILIES[] = {SweepFamily::Arc, SweepFamily::Wave, SweepFamily::Zigzag};
constexpr int SWEEP_FAMILY_COUNT = 3;
// A drag follows the melody where the melody has a shape to follow: its notes
// spread across enough of the register, and either move as a line, most steps
// carrying on the way the step before went, or repeat as a figure, most notes
// close to the note one to four places before. Noise in the pitch estimate
// does neither.
constexpr size_t CONTOUR_MIN_NODES = 4;
constexpr double CONTOUR_MIN_RANGE = 0.15;
constexpr double CONTOUR_MIN_LINE_SHARE = 0.6;
constexpr size_t CONTOUR_MAX_LAG = 4;
constexpr size_t CONTOUR_MIN_STEPS = 3;
constexpr double CONTOUR_CLOSE_SHARE_OF_RANGE = 0.2;
constexpr double CONTOUR_MIN_FIGURE_SHARE = 0.7;
// A short drag bends the way its melody moves once it moves this far.
constexpr double CONTOUR_MIN_TREND = 0.1;
// A melody drag puts each node in one of this many columns across its lane.
constexpr int STAR_COLUMNS = 4;
// How far a finger can be asked to slide, in playfield widths per second.
constexpr double MAX_DRAG_SPEED = 2;
// A finger lands this far from where it let go without travelling, and beyond
// that covers this many playfield widths a second: slower than a slide, since
// a jump has to land on its note rather than run through it.
constexpr double FINGER_REACH = 0.12;
constexpr double FINGER_SPEED = 1.5;

// Where the screen is crowded, a hand's cluster that does not line up in one
// column, an offset column or a stair, plays as one short drag: a line reads at
// a glance where scattered taps do not. Each keeps to one page, so the whole
// line is in view at once. The screen counts as crowded once this many notes
// are hit within the time it shows, centred on one of the cluster's taps.
constexpr size_t CROWDED_SCREEN_NOTES = 6;

using Shape = std::vector<double>;
using Fits = std::function<bool(double)>;

struct SlotSpan {
    int fromSlot;
    int toSlot;
};

double clampToPlayfield(double x) {
    return std::min(PLAYFIELD_MAX_X, std::max(PLAYFIELD_MIN_X, x));
}

int modulo(int value, int divisor) {
    return ((value % divisor) + divisor) % divisor;
}

int endSlotOf(const PlacedNote& note) {
    if (!note.dragNodes.empty()) {
        return note.dragNodes.back().slot;
    }

    return note.slot + note.durationSlots;
}

// ── Overlap ─────────────────────────────────────────────────────────────────

bool sharesTheScreen(const Occupancy& taken, const SlotSpan& span, const PagedGrid& grid) {
    const int slotGap = std::max({0, taken.fromSlot - span.toSlot, span.fromSlot - taken.toSlot});

    return (static_cast<double>(slotGap) / SLOTS_PER_BEAT) * grid.beatPeriodSec < CO_VISIBLE_SEC;
}

// Horizontal clearance two drawn things need at a given vertical separation.
// Level with each other they must be their summed half-widths apart; a note
// body's height apart they may share an x.
double requiredGapAt(double heightGap, double summedHalfWidths) {
    const double closeness = 1 - (heightGap / NOTE_HEIGHT) * (heightGap / NOTE_HEIGHT);

    return summedHalfWidths * std::sqrt(std::max(0.0, closeness));
}

// Negative when some note already on screen sits too close to this position.
double worstClearance(
    double x,
    const SlotSpan& span,
    double halfWidth,
    const PagedGrid& grid,
    const std::vector<Occupancy>& occupied) {
    const ScanYRange scanY = scanYRange(span.fromSlot, span.toSlot, grid.turns);
    double worst = std::numeric_limits<double>::infinity();

    for (const Occupancy& taken : occupied) {
        if (!sharesTheScreen(taken, span, grid)) continue;

        const double heightGap = scanYGap(taken.scanY, scanY);

        if (heightGap >= NOTE_HEIGHT) continue;

        worst = std::min(worst, std::abs(taken.x - x) - requiredGapAt(heightGap, halfWidth + taken.halfWidth));
    }

    return worst;
}

bool isClear(double x, const SlotSpan& span, double halfWidth, const PagedGrid& grid, const std::vector<Occupancy>& occupied) {
    return worstClearance(x, span, halfWidth, grid, occupied) >= 0;
}

// A note's head needs its full width of room. A hold's tail is drawn thin, so
// across the rest of its span it only needs its own.
bool bodyFits(double x, int slot, int endSlot, const PagedGrid& grid, const LayoutState& state) {
    if (!isClear(x, SlotSpan{slot, slot}, NOTE_HALF_WIDTH, grid, state.occupied)) {
        return false;
    }

    if (endSlot <= slot) {
        return true;
    }

    return isClear(x, SlotSpan{slot, endSlot}, HOLD_TAIL_HALF_WIDTH, grid, state.occupied);
}

// The wanted position first, then alternating outwards from it.
std::vector<double> candidateAnchors(double anchor) {
    std::vector<double> anchors = {clampToPlayfield(anchor)};

    for (int step = 1; step <= NUDGE_STEPS; step++) {
        anchors.push_back(clampToPlayfield(anchor + step * NUDGE_STEP));
        anchors.push_back(clampToPlayfield(anchor - step * NUDGE_STEP));
    }

    return anchors;
}

// The nearest position to the wanted one that clears everything on screen
// around it. Two notes drawn on top of each other are unreadable and
// unhittable, so this overrides the pattern.
std::optional<double> nudged(double wanted, const Fits& fits) {
    for (const double x : candidateAnchors(wanted)) {
        if (fits(x)) {
            return x;
        }
    }

    return std::nullopt;
}

// A note claims a body-sized patch where it sits. A hold claims that patch too,
// plus the narrow slab its tail runs down.
std::vector<Occupancy> footprintOf(const PlacedNote& note, const PageTurns& turns) {
    const ScanYRange headY = scanYRange(note.slot, note.slot, turns);
    const int endSlot = note.slot + note.durationSlots;
    std::vector<Occupancy> footprint;

    for (const double x : note.xs) {
        footprint.push_back({note.slot, note.slot, headY, x, NOTE_HALF_WIDTH});

        if (note.durationSlots > 0) {
            footprint.push_back({note.slot, endSlot, scanYRange(note.slot, endSlot, turns), x, HOLD_TAIL_HALF_WIDTH});
        }
    }

    for (const DragNode& node : note.dragNodes) {
        const ScanYRange nodeY = scanYRange(node.slot, node.slot, turns);

        footprint.push_back({node.slot, node.slot, nodeY, node.x, CHAIN_HALF_WIDTH});
    }

    return footprint;
}

void registerOccupancy(const PlacedNote& note, const PagedGrid& grid, LayoutState& state) {
    const std::vector<Occupancy> footprint = footprintOf(note, grid.turns);

    state.occupied.insert(state.occupied.end(), footprint.begin(), footprint.end());
}

void pruneOccupancy(int slot, const PagedGrid& grid, LayoutState& state) {
    const double windowSlots = (CO_VISIBLE_SEC / grid.beatPeriodSec) * SLOTS_PER_BEAT;

    std::erase_if(state.occupied, [&](const Occupancy& taken) {
        return taken.toSlot < slot - windowSlots;
    });
}

// ── Hands ───────────────────────────────────────────────────────────────────

HandState idleHand() {
    const double never = -std::numeric_limits<double>::infinity();

    return HandState{never, 0, never, std::nullopt, 0, 1, 0};
}

HandState& stateOf(Hand hand, LayoutState& state) {
    return state.hands[static_cast<size_t>(hand)];
}

Hand handAt(double x) {
    if (isOnRight(x)) {
        return Hand::Right;
    }

    return Hand::Left;
}

Hand otherHand(Hand hand) {
    if (hand == Hand::Left) {
        return Hand::Right;
    }

    return Hand::Left;
}

// A position given for the left hand, mirrored onto the right hand's half when it is the right's.
double fromLeft(double leftX, Hand hand) {
    if (hand == Hand::Right) {
        return 1 - leftX;
    }

    return leftX;
}

// A position given for the right hand, mirrored onto the left hand's half when it is the left's.
double fromRight(double rightX, Hand hand) {
    if (hand == Hand::Left) {
        return 1 - rightX;
    }

    return rightX;
}

// Along the screen towards the centre line.
double inwardsFor(Hand hand) {
    if (hand == Hand::Right) {
        return -1;
    }

    return 1;
}

bool isInReach(double x, Hand hand) {
    if (hand == Hand::Right) {
        return x >= RIGHT_REACH_MIN_X;
    }

    return x <= LEFT_REACH_MAX_X;
}

double edgeOf(Hand hand) {
    if (hand == Hand::Right) {
        return RIGHT_EDGE_X;
    }

    return LEFT_EDGE_X;
}

// The kick is the left hand's and the rest the right's, swapped every other phrase.
Hand homeHand(Voice voice, int slot, const PagedGrid& grid, int variation) {
    const int fromDownbeat = slot - grid.downbeatPhase * SLOTS_PER_BEAT;
    const int phrase = static_cast<int>(std::floor(static_cast<double>(fromDownbeat) / SLOTS_PER_PHRASE));
    const bool swapped = modulo(phrase + variation, 2) == 1;
    Hand hand = Hand::Right;

    if (voice == Voice::Low) {
        hand = Hand::Left;
    }

    if (swapped) {
        return otherHand(hand);
    }

    return hand;
}

bool isBusy(Hand hand, const SlotSpan& span, const LayoutState& state) {
    return std::ranges::any_of(state.busyHands, [&](const BusyHand& busy) {
        return busy.hand == hand && span.fromSlot <= busy.toSlot && span.toSlot >= busy.fromSlot;
    });
}

std::optional<Hand> freeOrNothing(Hand hand, const SlotSpan& span, const LayoutState& state) {
    if (isBusy(hand, span, state)) {
        return std::nullopt;
    }

    return hand;
}

bool keepsUp(Hand hand, int slot, const PagedGrid& grid, LayoutState& state) {
    const double restSec = ((slot - stateOf(hand, state).lastSlot) / SLOTS_PER_BEAT) * grid.beatPeriodSec;

    return restSec >= ONE_HAND_MIN_SEC;
}

// ── Fingers ─────────────────────────────────────────────────────────────────

// How far a finger gets in this many slots.
double fingerTravel(double slots, const PagedGrid& grid) {
    return FINGER_REACH + FINGER_SPEED * (slots / SLOTS_PER_BEAT) * grid.beatPeriodSec;
}

// Whether the hand can get from where it let go to the position by the slot.
bool isReachable(double x, Hand hand, int slot, const PagedGrid& grid, LayoutState& state) {
    const HandState& handState = stateOf(hand, state);

    return std::abs(x - handState.lastX) <= fingerTravel(slot - handState.letGoSlot, grid);
}

// The nearest position to the wanted one the hand can get to by the slot.
double withinReach(double wanted, Hand hand, int slot, const PagedGrid& grid, LayoutState& state) {
    const HandState& handState = stateOf(hand, state);
    const double reach = fingerTravel(slot - handState.letGoSlot, grid);

    return std::min(handState.lastX + reach, std::max(handState.lastX - reach, wanted));
}

// How far a position lies from the middle of its hand's half, from where all of the half is close at hand.
double distanceHome(double x, Hand hand) {
    return std::abs(x - fromLeft(HAND_MIDDLE_X, hand));
}

// How far a finger gets after a slot before the track's next note, without end once the track is over.
double travelBeforeNextNote(int afterSlot, const PagedGrid& grid, const LayoutState& state) {
    std::optional<int> nextSlot;

    for (const int slot : state.upcomingSlots) {
        if (slot > afterSlot && (!nextSlot || slot < *nextSlot)) nextSlot = slot;
    }

    if (!nextSlot) {
        return std::numeric_limits<double>::infinity();
    }

    return fingerTravel(*nextSlot - afterSlot, grid);
}

// The register's own hand unless it is tied up, or it would have to tap again
// faster than one hand can while the other hand has been resting longer.
std::optional<Hand> handFor(const NoteEvent& event, const PagedGrid& grid, LayoutState& state) {
    const SlotSpan span{event.slot, event.slot + event.durationSlots};
    const Hand home = homeHand(event.voice, event.slot, grid, state.variation);
    const Hand other = otherHand(home);

    if (isBusy(home, span, state)) {
        return freeOrNothing(other, span, state);
    }

    if (isBusy(other, span, state) || keepsUp(home, event.slot, grid, state)) {
        return home;
    }

    if (stateOf(other, state).lastSlot < stateOf(home, state).lastSlot) {
        return other;
    }

    return home;
}

// ── Build-up holds ──────────────────────────────────────────────────────────

// Not pruned like an ordinary placement: reservations are made for the whole
// track up front, and pruning from a late one would drop the early ones.
void claimHold(const PlacedNote& note, const PagedGrid& grid, LayoutState& state) {
    const int toSlot = note.slot + note.durationSlots;

    registerOccupancy(note, grid, state);
    state.busyHands.push_back(BusyHand{note.slot, toSlot, handAt(note.xs.front())});
    state.buildUps.push_back(BuildUp{note.slot, toSlot, state.buildUps.size() % 2 == 1});
}

// The build-up held at a slot, if any.
const BuildUp* buildUpAt(int slot, const LayoutState& state) {
    const auto found = std::ranges::find_if(state.buildUps, [&](const BuildUp& buildUp) {
        return slot >= buildUp.fromSlot && slot <= buildUp.toSlot;
    });

    if (found == state.buildUps.end()) {
        return nullptr;
    }

    return &*found;
}

// ── Single notes ────────────────────────────────────────────────────────────

// A cluster runs to CLUSTER_MAX_NOTES, or for as long as the hand keeps playing under a build-up.
bool continuesCluster(const HandState& handState, int slot, const LayoutState& state) {
    if (buildUpAt(slot, state) != nullptr) {
        return slot - handState.lastSlot <= BUILD_UP_GAP_SLOTS;
    }

    if (handState.clusterSize >= CLUSTER_MAX_NOTES) {
        return false;
    }

    return slot - handState.lastSlot <= CLUSTER_GAP_SLOTS;
}

// Every anchor, starting from the one this cluster is due.
std::vector<double> anchorsFrom(int first, Hand hand) {
    std::vector<double> anchors;

    for (int offset = 0; offset < CLUSTER_ANCHOR_COUNT; offset++) {
        anchors.push_back(fromLeft(CLUSTER_ANCHORS[(first + offset) % CLUSTER_ANCHOR_COUNT], hand));
    }

    return anchors;
}

// A repeated hit stacks in a column and a change of sound steps on, except under a build-up, whose shape decides.
bool stacksOn(const NoteEvent& event, const HandState& handState, const LayoutState& state) {
    const BuildUp* buildUp = buildUpAt(event.slot, state);

    if (buildUp != nullptr) {
        return !buildUp->isLadder;
    }

    return handState.lastVoice == event.voice;
}

// A note stacking on the last sidesteps only as far as it must to clear it; any
// other steps along a stair. Measured on screen, since around a page turn two
// notes a beat apart can sit level.
double clusterStepFor(const NoteEvent& event, const HandState& handState, const PagedGrid& grid, const LayoutState& state) {
    const PageTurns& turns = grid.turns;
    const int lastSlot = static_cast<int>(handState.lastSlot);
    const double heightGap = std::abs(scanYAt(event.slot, turns) - scanYAt(lastSlot, turns));
    double clearance = 0;

    if (heightGap < NOTE_HEIGHT) {
        clearance = requiredGapAt(heightGap, 2 * NOTE_HALF_WIDTH) + STAIR_MARGIN;
    }

    if (stacksOn(event, handState, state)) {
        return clearance;
    }

    return std::max(clearance, STAIR_STEP);
}

// The cluster's next step, turning back at the edge of the hand's half, and
// its reverse; where both are blocked, a full width beside the last note,
// which still keeps to the cluster, before anything is pushed.
std::vector<double> clusterSteps(
    const NoteEvent& event,
    const HandState& handState,
    Hand hand,
    const PagedGrid& grid,
    const LayoutState& state) {
    const double step = clusterStepFor(event, handState, grid, state);
    const double onwards = handState.lastX + handState.clusterDirection * step;
    const double back = handState.lastX - handState.clusterDirection * step;
    const double sidestepOnwards = handState.lastX + handState.clusterDirection * MAX_CLUSTER_STEP;
    const double sidestepBack = handState.lastX - handState.clusterDirection * MAX_CLUSTER_STEP;

    if (!isInReach(onwards, hand) || clampToPlayfield(onwards) != onwards) {
        return {back, onwards, sidestepBack, sidestepOnwards};
    }

    return {onwards, back, sidestepOnwards, sidestepBack};
}

// The next step of the hand's cluster, or every anchor once the hand has rested.
std::vector<double> clusterPattern(const NoteEvent& event, Hand hand, const PagedGrid& grid, LayoutState& state) {
    const HandState& handState = stateOf(hand, state);

    if (continuesCluster(handState, event.slot, state)) {
        return clusterSteps(event, handState, hand, grid, state);
    }

    return anchorsFrom(handState.clusterCount + state.variation, hand);
}

// Screen positions in order of preference.
std::vector<double> singleCandidates(const NoteEvent& event, Hand hand, const PagedGrid& grid, LayoutState& state) {
    const std::vector<double> pattern = clusterPattern(event, hand, grid, state);
    std::vector<double> candidates;

    if (event.durationSlots >= LONG_HOLD_SLOTS) {
        candidates.push_back(edgeOf(hand));
    }

    candidates.insert(candidates.end(), pattern.begin(), pattern.end());
    std::ranges::transform(candidates, candidates.begin(), clampToPlayfield);

    return candidates;
}

// Clusters head inwards and outwards by turns.
void startCluster(HandState& handState, Hand hand, const NoteEvent& event, double x) {
    handState.clusterCount++;
    handState.clusterSize = 1;
    handState.clusterDirection = inwardsFor(hand);

    if (handState.clusterCount % 2 == 0) {
        handState.clusterDirection = -inwardsFor(hand);
    }

    handState.lastSlot = event.slot;
    handState.letGoSlot = event.slot + event.durationSlots;
    handState.lastX = x;
    handState.lastVoice = event.voice;
}

// A stair keeps heading the way it moved; a column's sidestep comes back on
// the next note, so the column zigzags instead of drifting.
void rememberSingle(const NoteEvent& event, Hand hand, double x, LayoutState& state) {
    HandState& handState = stateOf(hand, state);

    if (!continuesCluster(handState, event.slot, state)) {
        startCluster(handState, hand, event, x);
        return;
    }

    const double moved = x - handState.lastX;

    if (moved != 0 && stacksOn(event, handState, state)) {
        handState.clusterDirection = -detail::signOf(moved);
    } else if (moved != 0) {
        handState.clusterDirection = detail::signOf(moved);
    }

    handState.clusterSize++;
    handState.lastSlot = event.slot;
    handState.letGoSlot = event.slot + event.durationSlots;
    handState.lastX = x;
    handState.lastVoice = event.voice;
}

PlacedNote singleNote(const NoteEvent& event, Hand hand, double x, LayoutState& state) {
    rememberSingle(event, hand, x, state);

    if (event.durationSlots > 0) {
        state.busyHands.push_back(BusyHand{event.slot, event.slot + event.durationSlots, hand});
    }

    return PlacedNote{event.slot, event.kind, {x}, event.durationSlots, {}};
}

Fits singleFits(const NoteEvent& event, Hand hand, const PagedGrid& grid, const LayoutState& state) {
    const int endSlot = event.slot + event.durationSlots;

    return [&event, hand, endSlot, &grid, &state](double x) {
        return isInReach(x, hand) && bodyFits(x, event.slot, endSlot, grid, state);
    };
}

// Fits, and the finger can get there from where it let go.
Fits reachableFits(const NoteEvent& event, Hand hand, const PagedGrid& grid, LayoutState& state) {
    const Fits fits = singleFits(event, hand, grid, state);

    return [fits, &event, hand, &grid, &state](double x) {
        return fits(x) && isReachable(x, hand, event.slot, grid, state);
    };
}

std::optional<PlacedNote> passedOn(const NoteEvent& event, Hand hand, const PagedGrid& grid, LayoutState& state) {
    const SlotSpan span{event.slot, event.slot + event.durationSlots};

    if (isBusy(hand, span, state) || !keepsUp(hand, event.slot, grid, state)) {
        return std::nullopt;
    }

    const std::vector<double> candidates = singleCandidates(event, hand, grid, state);
    const auto found = std::ranges::find_if(candidates, reachableFits(event, hand, grid, state));

    if (found == candidates.end()) {
        return std::nullopt;
    }

    return singleNote(event, hand, *found, state);
}

// A single note goes to its hand's cluster: the next step of the stair or
// column the hand is building, or the next anchor once the hand has rested,
// the first of them the finger can get to. A hand with no clear spot in reach
// passes the note to the other hand's cluster, if that hand is free and
// rested, before it is pushed aside, as little out of reach as it can be.
std::optional<PlacedNote> placeSingle(const NoteEvent& event, const PagedGrid& grid, LayoutState& state) {
    const std::optional<Hand> hand = handFor(event, grid, state);

    if (!hand) {
        return std::nullopt;
    }

    const Fits fits = singleFits(event, *hand, grid, state);
    const std::vector<double> candidates = singleCandidates(event, *hand, grid, state);
    const auto preferred = std::ranges::find_if(candidates, reachableFits(event, *hand, grid, state));

    if (preferred != candidates.end()) {
        return singleNote(event, *hand, *preferred, state);
    }

    std::optional<PlacedNote> passed = passedOn(event, otherHand(*hand), grid, state);

    if (passed) {
        return passed;
    }

    const std::optional<double> x = nudged(withinReach(candidates.front(), *hand, event.slot, grid, state), fits);

    if (!x) {
        return std::nullopt;
    }

    return singleNote(event, *hand, *x, state);
}

bool breaksCluster(const HandState& handState, int slot, double x) {
    return slot - handState.lastSlot <= CLUSTER_GAP_SLOTS && std::abs(x - handState.lastX) > MAX_CLUSTER_STEP;
}

// A repeated note keeps to its hand's half and close to the cluster the hand
// is playing, and only a hand free and rested enough plays it.
bool repeatFits(const NoteEvent& event, double x, const PagedGrid& grid, LayoutState& state) {
    const Hand hand = handAt(x);
    const int endSlot = event.slot + event.durationSlots;

    if (!isInReach(x, hand) || isBusy(hand, SlotSpan{event.slot, endSlot}, state)) {
        return false;
    }

    if (!keepsUp(hand, event.slot, grid, state) || breaksCluster(stateOf(hand, state), event.slot, x)) {
        return false;
    }

    return bodyFits(x, event.slot, endSlot, grid, state) && isReachable(x, hand, event.slot, grid, state);
}

std::optional<PlacedNote> placeRepeated(const NoteEvent& event, double x, const PagedGrid& grid, LayoutState& state) {
    if (!repeatFits(event, x, grid, state)) {
        return std::nullopt;
    }

    return singleNote(event, handAt(x), x, state);
}

NoteEvent asSingle(NoteEvent event) {
    event.chordSize = 1;

    return event;
}

// ── Chords ──────────────────────────────────────────────────────────────────

const std::vector<double>& chordHalfGaps(const NoteEvent& event) {
    if (event.chordSize > 2) {
        return TRIPLE_HALF_GAPS;
    }

    if (event.durationSlots > 0) {
        return HELD_PAIR_HALF_GAPS;
    }

    if (event.voice == Voice::Low) {
        return LOW_PAIR_HALF_GAPS;
    }

    if (event.voice == Voice::Mid) {
        return MID_PAIR_HALF_GAPS;
    }

    return HIGH_PAIR_HALF_GAPS;
}

std::vector<double> mirroredChord(double halfGap, int chordSize) {
    if (chordSize > 2) {
        return {CENTRE_X - halfGap, CENTRE_X, CENTRE_X + halfGap};
    }

    return {CENTRE_X - halfGap, CENTRE_X + halfGap};
}

// A held pair ties up both hands until it lets go.
void rememberChord(const NoteEvent& event, const std::vector<double>& xs, LayoutState& state) {
    for (const double x : {xs.front(), xs.back()}) {
        const Hand hand = handAt(x);

        startCluster(stateOf(hand, state), hand, event, x);

        if (event.durationSlots > 0) {
            state.busyHands.push_back(BusyHand{event.slot, event.slot + event.durationSlots, hand});
        }
    }
}

// Each hand can get to its outer member.
bool chordIsReachable(const std::vector<double>& xs, int slot, const PagedGrid& grid, LayoutState& state) {
    return isReachable(xs.front(), Hand::Left, slot, grid, state) && isReachable(xs.back(), Hand::Right, slot, grid, state);
}

std::optional<std::vector<double>> chordSpacing(const NoteEvent& event, const SlotSpan& span, const PagedGrid& grid, LayoutState& state) {
    std::vector<double> halfGaps = chordHalfGaps(event);
    std::vector<std::vector<double>> clear;

    halfGaps.push_back(WIDEST_HALF_GAP);

    for (const double halfGap : halfGaps) {
        std::vector<double> xs = mirroredChord(halfGap, event.chordSize);
        const bool fits = std::ranges::all_of(xs, [&](double x) { return bodyFits(x, span.fromSlot, span.toSlot, grid, state); });

        if (fits) clear.push_back(std::move(xs));
    }

    const auto reachable = std::ranges::find_if(clear, [&](const std::vector<double>& xs) {
        return chordIsReachable(xs, event.slot, grid, state);
    });

    if (reachable != clear.end()) {
        return *reachable;
    }

    if (clear.empty()) {
        return std::nullopt;
    }

    return clear.front();
}

// Mirrored about the centre line at the first spacing that is clear and that
// both hands can get to, else the first that is clear, else a single note:
// one hand per side is what makes a chord read as a chord, and losing the
// accent beats losing the hit. Each hand starts a cluster from its own member.
std::optional<PlacedNote> placeChord(const NoteEvent& event, const PagedGrid& grid, LayoutState& state) {
    const SlotSpan span{event.slot, event.slot + event.durationSlots};

    if (isBusy(Hand::Left, span, state) || isBusy(Hand::Right, span, state)) {
        return placeSingle(asSingle(event), grid, state);
    }

    const std::optional<std::vector<double>> xs = chordSpacing(event, span, grid, state);

    if (!xs) {
        return placeSingle(asSingle(event), grid, state);
    }

    rememberChord(event, *xs, state);

    return PlacedNote{event.slot, event.kind, *xs, event.durationSlots, {}};
}

// ── Drag shapes ─────────────────────────────────────────────────────────────

std::vector<int> dragSlots(const NoteEvent& event) {
    std::vector<int> slots = {event.slot};

    for (const int offset : event.dragNodeSlots) {
        slots.push_back(event.slot + offset);
    }

    return slots;
}

bool showsArc(const std::vector<int>& pageSlots, const PageTurns& turns) {
    if (pageSlots.size() < PAGE_SWEEP_MIN_NODES_PER_PAGE) {
        return false;
    }

    return std::ranges::any_of(pageSlots, [&](int slot) {
        const double scanY = scanYAt(slot, turns);

        return scanY >= PAGE_MIDDLE_FROM && scanY <= PAGE_MIDDLE_TO;
    });
}

bool isPageSweep(const std::vector<int>& slots, const PageTurns& turns) {
    if (slots.back() - slots.front() < slotsPerPageAt(slots.front(), turns) * PAGE_SWEEP_MIN_PAGES) {
        return false;
    }

    return std::ranges::all_of(slotsByPage(slots, turns), [&](const std::vector<int>& pageSlots) {
        return showsArc(pageSlots, turns);
    });
}

double triangleWave(double phase) {
    if (phase < 0.25) {
        return 4 * phase;
    }

    if (phase < 0.75) {
        return 2 - 4 * phase;
    }

    return 4 * phase - 4;
}

// How far out a sweep stands at each height of the page, zero at both edges:
// half a sine for an arc, a whole one for a wave, and for a zigzag straight
// lines out, across and back.
double sweepProfile(SweepFamily family, double scanY) {
    if (family == SweepFamily::Wave) {
        return std::sin(2 * std::numbers::pi * scanY);
    }

    if (family == SweepFamily::Zigzag) {
        return triangleWave(scanY);
    }

    return std::sin(std::numbers::pi * scanY);
}

// Across each page from the drag line at one page edge to the line again at
// the other, straying out by the family's profile on the way and the other
// way on the next page.
Shape pageSweepShape(
    const std::vector<int>& slots,
    const PageTurns& turns,
    const Lane& lane,
    SweepFamily family,
    double bow) {
    const int headPage = pageOfSlot(slots.front(), turns);
    Shape xs;

    for (const int slot : slots) {
        double side = bow;

        if (modulo(pageOfSlot(slot, turns) - headPage, 2) == 1) {
            side = -bow;
        }

        xs.push_back(lane.centre + side * lane.bulge * sweepProfile(family, scanYAt(slot, turns)));
    }

    return xs;
}

// Each node's place in the drag's time, from 0 at the head to 1 at the last node.
std::vector<double> progressOf(const std::vector<int>& slots) {
    const int first = slots.front();
    const double length = slots.back() - first;
    std::vector<double> progress;

    for (const int slot : slots) {
        progress.push_back((slot - first) / length);
    }

    return progress;
}

// A quarter sine across the drag line, outwards for direction 1, steep first and easing off.
Shape curveShape(const std::vector<int>& slots, const Lane& lane, double direction) {
    Shape xs;

    for (const double progress : progressOf(slots)) {
        xs.push_back(lane.centre + direction * lane.curveBulge * (2 * std::sin((std::numbers::pi / 2) * progress) - 1));
    }

    return xs;
}

// A straight line across the drag line, outwards for direction 1.
Shape slideShape(size_t nodeCount, const Lane& lane, double direction) {
    const double middle = (static_cast<double>(nodeCount) - 1) / 2;
    Shape xs;

    for (size_t index = 0; index < nodeCount; index++) {
        xs.push_back(lane.centre + direction * lane.slideStep * (static_cast<double>(index) - middle));
    }

    return xs;
}

// ── Melody contours ─────────────────────────────────────────────────────────

bool movesAsLine(const std::vector<double>& pitches) {
    int carriedOn = 0;

    for (size_t index = 2; index < pitches.size(); index++) {
        const double before = pitches[index - 1] - pitches[index - 2];
        const double step = pitches[index] - pitches[index - 1];

        if (before * step > 0) carriedOn++;
    }

    return carriedOn / (static_cast<double>(pitches.size()) - 2) >= CONTOUR_MIN_LINE_SHARE;
}

// The share of notes within the closeness of the note lag places before them.
double closeShare(const std::vector<double>& pitches, size_t lag, double closeness) {
    int close = 0;

    for (size_t index = lag; index < pitches.size(); index++) {
        if (std::abs(pitches[index] - pitches[index - lag]) <= closeness) close++;
    }

    return close / static_cast<double>(pitches.size() - lag);
}

bool repeatsAsFigure(const std::vector<double>& pitches, double range) {
    for (size_t lag = 1; lag <= CONTOUR_MAX_LAG && pitches.size() - lag >= CONTOUR_MIN_STEPS; lag++) {
        if (closeShare(pitches, lag, range * CONTOUR_CLOSE_SHARE_OF_RANGE) >= CONTOUR_MIN_FIGURE_SHARE) return true;
    }

    return false;
}

bool hasContour(const std::vector<double>& pitches) {
    if (pitches.size() < CONTOUR_MIN_NODES) {
        return false;
    }

    const auto [lowest, highest] = std::ranges::minmax(pitches);
    const double range = highest - lowest;

    if (range < CONTOUR_MIN_RANGE) {
        return false;
    }

    return movesAsLine(pitches) || repeatsAsFigure(pitches, range);
}

// Outwards for a melody that rises from head to last node, inwards for one that falls.
double contourDirection(const std::vector<double>& pitches, double fallback) {
    if (pitches.size() < 2) {
        return fallback;
    }

    const double rise = pitches.back() - pitches.front();

    if (std::abs(rise) < CONTOUR_MIN_TREND) {
        return fallback;
    }

    return detail::signOf(rise);
}

double withinSlideOf(const Shape& xs, double wanted, const std::vector<int>& slots, size_t index, const PagedGrid& grid) {
    if (index == 0) {
        return wanted;
    }

    const double previous = xs[index - 1];
    const double gapSec = (static_cast<double>(slots[index] - slots[index - 1]) / SLOTS_PER_BEAT) * grid.beatPeriodSec;
    const double reach = MAX_DRAG_SPEED * gapSec;

    return std::min(previous + reach, std::max(previous - reach, wanted));
}

// Each node in the column its pitch ranks in among the drag's own notes,
// higher further out for orientation 1, so the trail draws the melody like a
// constellation. A jump too wide for a finger to slide in the time between
// two nodes is cut short.
Shape starShape(
    const std::vector<double>& pitches,
    const std::vector<int>& slots,
    const PagedGrid& grid,
    const Lane& lane,
    double orientation) {
    const auto [lowest, highest] = std::ranges::minmax(pitches);
    const double range = highest - lowest;
    Shape xs;

    for (size_t index = 0; index < pitches.size(); index++) {
        const double column = detail::roundHalfUp(((pitches[index] - lowest) / range) * (STAR_COLUMNS - 1));
        const double wanted = lane.centre + orientation * lane.bulge * ((2 * column) / (STAR_COLUMNS - 1) - 1);

        xs.push_back(withinSlideOf(xs, wanted, slots, index, grid));
    }

    return xs;
}

// ── Lanes and families ──────────────────────────────────────────────────────

// A drag free to cross the playfield that finds no room there keeps to its own half.
std::vector<const Lane*> lanesFor(const NoteEvent& event) {
    if (event.reach == DragReach::Whole) {
        return {&WIDE_LANE, &HAND_LANE};
    }

    if (event.reach == DragReach::Pair) {
        return {&PAIR_LANE};
    }

    return {&HAND_LANE};
}

// The lane a drag that fits nowhere keeps to.
const Lane& ownLaneOf(const NoteEvent& event) {
    if (event.reach == DragReach::Pair) {
        return PAIR_LANE;
    }

    return HAND_LANE;
}

// A glide bows out across every page it crosses and back, the other way on the
// next page, so its run down one page and up the next draws an oval across the
// turn. It keeps the arc however few its nodes: on a fast page a glide has one
// at the page's edge and one at its middle, and that is enough to draw it.
std::vector<Shape> glideShapes(const std::vector<int>& slots, const PageTurns& turns, const Lane& lane, double first) {
    return {pageSweepShape(slots, turns, lane, SweepFamily::Arc, -first), pageSweepShape(slots, turns, lane, SweepFamily::Arc, first)};
}

int sweepFamilyIndexFor(const LayoutState& state) {
    return modulo(state.songStyle + state.sectionIndex + state.variation, SWEEP_FAMILY_COUNT);
}

std::vector<Shape> smoothShapes(
    const NoteEvent& event,
    const std::vector<int>& slots,
    const PagedGrid& grid,
    const Lane& lane,
    double first,
    int familyIndex) {
    const PageTurns& turns = grid.turns;

    if (isPageSweep(slots, turns)) {
        std::vector<Shape> shapes;

        // Every family, the section's own first, for a sweep its own family has no room for.
        for (int offset = 0; offset < SWEEP_FAMILY_COUNT; offset++) {
            const SweepFamily family = SWEEP_FAMILIES[(familyIndex + offset) % SWEEP_FAMILY_COUNT];

            shapes.push_back(pageSweepShape(slots, turns, lane, family, -first));
            shapes.push_back(pageSweepShape(slots, turns, lane, family, first));
        }

        return shapes;
    }

    const double direction = contourDirection(event.dragPitches, -first);

    if (event.dragNodeSlots.size() >= SWEEP_MIN_TRAILING_NODES) {
        return {curveShape(slots, lane, direction), curveShape(slots, lane, -direction)};
    }

    return {slideShape(slots.size(), lane, direction), slideShape(slots.size(), lane, -direction)};
}

std::vector<Shape> laneShapes(
    const NoteEvent& event,
    const std::vector<int>& slots,
    const PagedGrid& grid,
    const Lane& lane,
    const LayoutState& state) {
    const double first = modulo(state.dragCount + state.variation, 2) * 2 - 1;

    if (event.isGlide) {
        return glideShapes(slots, grid.turns, lane, first);
    }

    std::vector<Shape> smooth = smoothShapes(event, slots, grid, lane, first, sweepFamilyIndexFor(state));

    if (!hasContour(event.dragPitches)) {
        return smooth;
    }

    std::vector<Shape> shapes = {
        starShape(event.dragPitches, slots, grid, lane, 1),
        starShape(event.dragPitches, slots, grid, lane, -1),
    };

    shapes.insert(shapes.end(), smooth.begin(), smooth.end());

    return shapes;
}

Shape onScreen(const Shape& local, double shift, Hand hand) {
    Shape xs;

    for (const double x : local) {
        xs.push_back(clampToPlayfield(fromRight(x + shift, hand)));
    }

    return xs;
}

// Screen positions for the head and every node, one array per shape, in order
// of preference: a constellation of the drag's melody where the melody has a
// shape, else a smooth sweep, curve or slide, bowing out and in by turns from
// one drag to the next; on the drag line first and then shifted off it.
std::vector<Shape> dragShapes(
    const NoteEvent& event,
    const std::vector<int>& slots,
    Hand hand,
    const PagedGrid& grid,
    const LayoutState& state) {
    std::vector<Shape> shapes;

    for (const Lane* lane : lanesFor(event)) {
        for (const Shape& local : laneShapes(event, slots, grid, *lane, state)) {
            for (const double shift : lane->shifts) {
                shapes.push_back(onScreen(local, shift, hand));
            }
        }
    }

    return shapes;
}

// The shape a drag that fits nowhere is pushed into the clear from: its first in its own lane.
Shape fallbackShape(
    const NoteEvent& event,
    const std::vector<int>& slots,
    Hand hand,
    const PagedGrid& grid,
    const LayoutState& state) {
    return onScreen(laneShapes(event, slots, grid, ownLaneOf(event), state).front(), 0, hand);
}

// ── Drags ───────────────────────────────────────────────────────────────────

// Where a drag's head and nodes go and the hand that plays it, which a drag
// across the playfield no longer shows by its head.
struct DragShape {
    Hand hand;
    std::vector<int> slots;
    Shape xs;
};

bool dragFits(const std::vector<int>& slots, const Shape& xs, const PagedGrid& grid, const std::vector<Occupancy>& occupied) {
    if (!isClear(xs.front(), SlotSpan{slots.front(), slots.front()}, NOTE_HALF_WIDTH, grid, occupied)) {
        return false;
    }

    for (size_t index = 1; index < slots.size(); index++) {
        if (!isClear(xs[index], SlotSpan{slots[index], slots[index]}, CHAIN_HALF_WIDTH, grid, occupied)) return false;
    }

    return true;
}

// Each node of the wanted shape moved to the nearest clear spot within the hand's reach, or left out.
std::optional<DragShape> nearestClearDrag(
    const std::vector<int>& slots,
    const Shape& wanted,
    Hand hand,
    const PagedGrid& grid,
    const LayoutState& state) {
    const int headSlot = slots.front();
    const std::optional<double> head = nudged(wanted.front(), [&](double x) {
        return isInReach(x, hand) && bodyFits(x, headSlot, headSlot, grid, state);
    });

    if (!head) {
        return std::nullopt;
    }

    DragShape kept{hand, {headSlot}, {*head}};

    for (size_t index = 1; index < slots.size(); index++) {
        const SlotSpan span{slots[index], slots[index]};
        const std::optional<double> x = nudged(wanted[index], [&](double candidate) {
            return isInReach(candidate, hand) && isClear(candidate, span, CHAIN_HALF_WIDTH, grid, state.occupied);
        });

        if (!x) continue;

        kept.slots.push_back(slots[index]);
        kept.xs.push_back(*x);
    }

    if (static_cast<double>(kept.slots.size()) < std::max(2.0, static_cast<double>(slots.size()) / 2)) {
        return std::nullopt;
    }

    return kept;
}

// Drags change hands from one to the next, starting from the register's own
// hand; a hand tied up anywhere along the drag is never asked to drag.
std::vector<Hand> dragHands(const NoteEvent& event, const SlotSpan& span, const PagedGrid& grid, const LayoutState& state) {
    Hand preferred = homeHand(event.voice, event.slot, grid, state.variation);
    std::vector<Hand> hands;

    if (modulo(state.dragCount, 2) == 1) {
        preferred = otherHand(preferred);
    }

    for (const Hand hand : {preferred, otherHand(preferred)}) {
        if (!isBusy(hand, span, state)) hands.push_back(hand);
    }

    return hands;
}

// How far the finger falls short of following a drag: how much further than it
// can reach the head lies from where the hand let go, plus how much further the
// last node lies from the middle of its half than the hand gets by the next
// note. Zero for a drag it can follow.
double dragStrain(const DragShape& shape, double homeTravel, const PagedGrid& grid, const LayoutState& state) {
    const HandState& handState = state.hands[static_cast<size_t>(shape.hand)];
    const double headReach = fingerTravel(shape.slots.front() - handState.letGoSlot, grid);
    const double headStrain = std::max(0.0, std::abs(shape.xs.front() - handState.lastX) - headReach);
    const double tailStrain = std::max(0.0, distanceHome(shape.xs.back(), shape.hand) - homeTravel);

    return headStrain + tailStrain;
}

// The first shape of least strain.
std::optional<DragShape> leastStrained(
    const std::vector<DragShape>& shapes,
    double homeTravel,
    const PagedGrid& grid,
    const LayoutState& state) {
    std::vector<double> strains;

    for (const DragShape& shape : shapes) strains.push_back(dragStrain(shape, homeTravel, grid, state));

    const auto least = std::ranges::min_element(strains);

    if (least == strains.end()) {
        return std::nullopt;
    }

    return shapes[static_cast<size_t>(least - strains.begin())];
}

// Of the shapes that clear the screen, hand by hand in order of preference,
// the first the finger can follow, else the one it comes nearest to following;
// failing every shape, each node pushed into the clear.
std::optional<DragShape> clearDragShape(
    const NoteEvent& event,
    const std::vector<int>& slots,
    const std::vector<Hand>& hands,
    const PagedGrid& grid,
    const LayoutState& state) {
    std::vector<DragShape> clear;

    for (const Hand hand : hands) {
        std::vector<Shape> shapes = dragShapes(event, slots, hand, grid, state);

        std::erase_if(shapes, [&](const Shape& xs) { return !dragFits(slots, xs, grid, state.occupied); });

        for (Shape& xs : shapes) clear.push_back(DragShape{hand, slots, std::move(xs)});
    }

    std::optional<DragShape> easiest = leastStrained(clear, travelBeforeNextNote(slots.back(), grid, state), grid, state);

    if (easiest) {
        return easiest;
    }

    for (const Hand hand : hands) {
        std::optional<DragShape> shape =
            nearestClearDrag(slots, fallbackShape(event, slots, hand, grid, state), hand, grid, state);

        if (shape) return shape;
    }

    return std::nullopt;
}

// The dragging hand ends up at the last node, and starts a cluster afresh after it.
void rememberDrag(const NoteEvent& event, const DragShape& shape, LayoutState& state) {
    HandState& handState = stateOf(shape.hand, state);

    state.busyHands.push_back(BusyHand{shape.slots.front(), shape.slots.back(), shape.hand});
    state.dragCount++;
    handState.lastSlot = shape.slots.back();
    handState.letGoSlot = shape.slots.back();
    handState.lastX = shape.xs.back();
    handState.lastVoice = event.voice;
    handState.clusterSize = CLUSTER_MAX_NOTES;
}

// The drag takes a shape whose head and nodes all clear what is on screen,
// the one the finger can best follow; failing every shape, each node goes to
// the nearest clear spot. A node with nowhere to go is left out, since a node
// buried under another note is worse than none, and with half the drag left
// out the drag is dropped.
std::optional<PlacedNote> placeDrag(const NoteEvent& event, const PagedGrid& grid, LayoutState& state) {
    const std::vector<int> slots = dragSlots(event);
    const SlotSpan span{slots.front(), slots.back()};
    const std::optional<DragShape> shape = clearDragShape(event, slots, dragHands(event, span, grid, state), grid, state);

    if (!shape) {
        return std::nullopt;
    }

    rememberDrag(event, *shape, state);

    PlacedNote note{event.slot, NoteKind::Drag, {shape->xs.front()}, 0, {}};

    for (size_t index = 1; index < shape->slots.size(); index++) {
        note.dragNodes.push_back(DragNode{shape->slots[index], shape->xs[index]});
    }

    return note;
}

// ── Placement ───────────────────────────────────────────────────────────────

std::optional<PlacedNote> buildNote(
    const NoteEvent& event,
    std::optional<double> wantedX,
    const PagedGrid& grid,
    LayoutState& state) {
    if (event.kind == NoteKind::Drag) {
        return placeDrag(event, grid, state);
    }

    if (event.chordSize > 1) {
        return placeChord(event, grid, state);
    }

    if (wantedX) {
        std::optional<PlacedNote> repeated = placeRepeated(event, *wantedX, grid, state);

        if (repeated) return repeated;
    }

    return placeSingle(event, grid, state);
}

// Returns nothing when the playfield has no room left around this moment. A
// note drawn under another one cannot be read or hit, so dropping it is better
// than placing it.
std::optional<PlacedNote> placeEvent(
    const NoteEvent& event,
    std::optional<double> wantedX,
    const PagedGrid& grid,
    LayoutState& state) {
    std::erase_if(state.busyHands, [&](const BusyHand& hand) { return hand.toSlot < event.slot; });

    std::optional<PlacedNote> note = buildNote(event, wantedX, grid, state);

    if (note) {
        rememberPlaced(*note, grid, state);
    }

    return note;
}

// ── Motifs ──────────────────────────────────────────────────────────────────

// A single note's place in its half bar, which a later half bar's note matches.
struct MotifKey {
    int offsetSlot;
    NoteKind kind;

    bool operator==(const MotifKey&) const = default;
};

using MotifKeys = std::vector<std::optional<MotifKey>>;
using WantedXs = std::vector<std::optional<double>>;

// A half bar's single notes as first laid out, for later half bars to repeat.
struct Motif {
    // Where each single note went, in the order they were laid out.
    std::vector<std::pair<MotifKey, double>> xs;
    // How far a shift moves each hand's notes, in the left hand's terms; indexed by Hand.
    std::array<double, 2> shifts;
    // Half bars that have taken this shape, counting the first.
    int uses;
};

std::optional<double> motifX(const Motif& motif, const MotifKey& key) {
    for (const auto& [noteKey, x] : motif.xs) {
        if (noteKey == key) return x;
    }

    return std::nullopt;
}

void setMotifX(Motif& motif, const MotifKey& key, double x) {
    for (auto& [noteKey, noteX] : motif.xs) {
        if (noteKey == key) {
            noteX = x;
            return;
        }
    }

    motif.xs.emplace_back(key, x);
}

int halfBarStartOf(int slot, const PagedGrid& grid) {
    const int downbeatSlot = grid.downbeatPhase * SLOTS_PER_BEAT;
    const int halfBars = static_cast<int>(std::floor(static_cast<double>(slot - downbeatSlot) / MOTIF_SLOTS));

    return downbeatSlot + halfBars * MOTIF_SLOTS;
}

std::vector<std::vector<NoteEvent>> eventsByHalfBar(const std::vector<NoteEvent>& events, const PagedGrid& grid) {
    std::vector<std::vector<NoteEvent>> groups;
    std::optional<int> lastStart;

    for (const NoteEvent& event : events) {
        const int start = halfBarStartOf(event.slot, grid);

        if (lastStart != start) groups.emplace_back();

        groups.back().push_back(event);
        lastStart = start;
    }

    return groups;
}

// Single notes take part in motifs, except under a build-up, where the column or ladder rules.
std::optional<MotifKey> motifKeyOf(const NoteEvent& event, int halfBarStart, const LayoutState& state) {
    if (event.kind == NoteKind::Drag || event.chordSize > 1 || buildUpAt(event.slot, state) != nullptr) {
        return std::nullopt;
    }

    return MotifKey{event.slot - halfBarStart, event.kind};
}

MotifKeys motifKeysOf(const std::vector<NoteEvent>& events, const PagedGrid& grid, const LayoutState& state) {
    const int start = halfBarStartOf(events.front().slot, grid);
    MotifKeys keys;

    for (const NoteEvent& event : events) {
        keys.push_back(motifKeyOf(event, start, state));
    }

    return keys;
}

size_t sharedNotes(const Motif& motif, const MotifKeys& keys) {
    return static_cast<size_t>(std::ranges::count_if(keys, [&](const std::optional<MotifKey>& key) {
        return key.has_value() && motifX(motif, *key).has_value();
    }));
}

// The motif sharing the most notes with the half bar, the latest of equals, if it shares enough.
std::optional<size_t> closestMotif(const std::vector<Motif>& motifs, const MotifKeys& keys) {
    const auto present = static_cast<size_t>(std::ranges::count_if(keys, [](const std::optional<MotifKey>& key) {
        return key.has_value();
    }));
    std::optional<size_t> best;
    double bestShare = MOTIF_MIN_SHARED;

    for (size_t index = 0; index < motifs.size(); index++) {
        const size_t shared = sharedNotes(motifs[index], keys);
        const double share = static_cast<double>(shared) / static_cast<double>(motifs[index].xs.size() + present - shared);

        if (shared < MOTIF_MIN_NOTES || share < bestShare) continue;

        best = index;
        bestShare = share;
    }

    return best;
}

// Inwards for a hand whose notes keep to the outer part of its half, else outwards.
double shiftFor(const Motif& motif, Hand hand) {
    double total = 0;
    int count = 0;

    for (const auto& [key, x] : motif.xs) {
        if (handAt(x) != hand) continue;

        total += fromLeft(x, hand);
        count++;
    }

    if (total / std::max(1, count) < HAND_MIDDLE_X) {
        return MOTIF_SHIFT;
    }

    return -MOTIF_SHIFT;
}

void addMotif(std::vector<Motif>& motifs, const MotifKeys& keys, const std::vector<std::optional<PlacedNote>>& placed) {
    Motif motif{{}, {0, 0}, 1};

    for (size_t index = 0; index < keys.size(); index++) {
        if (!keys[index] || !placed[index]) continue;

        setMotifX(motif, *keys[index], placed[index]->xs.front());
    }

    if (motif.xs.size() < MOTIF_MIN_NOTES) {
        return;
    }

    motif.shifts = {shiftFor(motif, Hand::Left), shiftFor(motif, Hand::Right)};
    motifs.push_back(std::move(motif));
}

std::optional<double> transformedX(const Motif& motif, const std::optional<MotifKey>& key, MotifTransform transform) {
    if (!key) {
        return std::nullopt;
    }

    const std::optional<double> x = motifX(motif, *key);

    if (!x) {
        return std::nullopt;
    }

    const Hand hand = handAt(*x);
    double local = fromLeft(*x, hand);
    Hand target = hand;

    if (transform == MotifTransform::Shift || transform == MotifTransform::MirrorShift) {
        local += motif.shifts[static_cast<size_t>(hand)];
    }

    if (transform == MotifTransform::Mirror || transform == MotifTransform::MirrorShift) {
        target = otherHand(hand);
    }

    return clampToPlayfield(fromLeft(local, target));
}

int clearCount(const WantedXs& xs, const std::vector<NoteEvent>& events, const PagedGrid& grid, LayoutState& state) {
    int clear = 0;

    for (size_t index = 0; index < xs.size(); index++) {
        if (xs[index] && repeatFits(events[index], *xs[index], grid, state)) clear++;
    }

    return clear;
}

// Where each note of the half bar goes under the transform due, or the next
// one round that clears more of them, or none for a note the motif lacks.
WantedXs motifPositions(
    const Motif& motif,
    const MotifKeys& keys,
    const std::vector<NoteEvent>& events,
    const PagedGrid& grid,
    LayoutState& state) {
    const int due = motif.uses + state.variation;
    WantedXs best;
    int bestClear = -1;

    for (int turn = 0; turn < MOTIF_TRANSFORM_COUNT; turn++) {
        const MotifTransform transform = MOTIF_TRANSFORMS[modulo(due + turn, MOTIF_TRANSFORM_COUNT)];
        WantedXs xs;

        for (const std::optional<MotifKey>& key : keys) {
            xs.push_back(transformedX(motif, key, transform));
        }

        const int clear = clearCount(xs, events, grid, state);

        if (clear <= bestClear) continue;

        best = std::move(xs);
        bestClear = clear;
    }

    return best;
}

// A half bar like no earlier one is laid out afresh and becomes a motif itself.
std::vector<PlacedNote> placeFresh(
    const std::vector<NoteEvent>& events,
    const MotifKeys& keys,
    std::vector<Motif>& motifs,
    const PagedGrid& grid,
    LayoutState& state) {
    std::vector<std::optional<PlacedNote>> placed;
    std::vector<PlacedNote> kept;

    for (const NoteEvent& event : events) {
        placed.push_back(placeEvent(event, std::nullopt, grid, state));
    }

    addMotif(motifs, keys, placed);

    for (const std::optional<PlacedNote>& note : placed) {
        if (note) kept.push_back(*note);
    }

    return kept;
}

// A half bar like an earlier one repeats its shape.
std::vector<PlacedNote> placeHalfBar(
    const std::vector<NoteEvent>& events,
    std::vector<Motif>& motifs,
    const PagedGrid& grid,
    LayoutState& state) {
    const MotifKeys keys = motifKeysOf(events, grid, state);
    const std::optional<size_t> motifIndex = closestMotif(motifs, keys);

    if (!motifIndex) {
        return placeFresh(events, keys, motifs, grid, state);
    }

    Motif& motif = motifs[*motifIndex];
    const WantedXs wanted = motifPositions(motif, keys, events, grid, state);
    std::vector<PlacedNote> placed;

    motif.uses++;

    for (size_t index = 0; index < events.size(); index++) {
        std::optional<PlacedNote> note = placeEvent(events[index], wanted[index], grid, state);

        if (note) placed.push_back(std::move(*note));
    }

    return placed;
}

// ── Short drags ─────────────────────────────────────────────────────────────

// Indexes into the chart's notes of one hand's run of taps.
using Cluster = std::vector<size_t>;

bool touchesHalf(const PlacedNote& note, Hand hand) {
    const bool member = std::ranges::any_of(note.xs, [hand](double x) { return handAt(x) == hand; });

    return member || std::ranges::any_of(note.dragNodes, [hand](const DragNode& node) { return handAt(node.x) == hand; });
}

bool isSingleTap(const PlacedNote& note) {
    return note.kind == NoteKind::Tap && note.xs.size() == 1;
}

bool joinsCluster(const PlacedNote& last, size_t size, const PlacedNote& note, const PageTurns& turns) {
    if (size >= static_cast<size_t>(CLUSTER_MAX_NOTES) || note.slot - last.slot > CLUSTER_GAP_SLOTS) {
        return false;
    }

    return pageOfSlot(note.slot, turns) == pageOfSlot(last.slot, turns);
}

// A tap that follows on joins the latest cluster, a later one starts the next, and any other note closes it.
void extendClusters(std::vector<Cluster>& clusters, const std::vector<PlacedNote>& notes, size_t index, const PageTurns& turns) {
    const PlacedNote& note = notes[index];

    if (!isSingleTap(note)) {
        clusters.emplace_back();
        return;
    }

    const Cluster& current = clusters.back();

    if (!current.empty() && !joinsCluster(notes[current.back()], current.size(), note, turns)) {
        clusters.push_back(Cluster{index});
        return;
    }

    clusters.back().push_back(index);
}

// A hand's runs of single taps on one page: each tap within a beat of the one
// before, as many as a cluster holds. Any other note the hand plays ends the run.
std::vector<Cluster> handClusters(const std::vector<PlacedNote>& notes, Hand hand, const PageTurns& turns) {
    std::vector<Cluster> clusters(1);

    for (size_t index = 0; index < notes.size(); index++) {
        if (touchesHalf(notes[index], hand)) extendClusters(clusters, notes, index, turns);
    }

    std::erase_if(clusters, [](const Cluster& cluster) { return cluster.size() < 2; });

    return clusters;
}

bool isOneColumn(const Cluster& cluster, const std::vector<PlacedNote>& notes) {
    return std::ranges::all_of(cluster, [&](size_t index) { return notes[index].xs.front() == notes[cluster.front()].xs.front(); });
}

// Whether some hold is down at a slot, or let go too recently for its hand to play again.
bool isHeldAt(int slot, const std::vector<PlacedNote>& notes, double holdClearanceSlots) {
    return std::ranges::any_of(notes, [&](const PlacedNote& note) {
        return note.durationSlots > 0 && slot >= note.slot && slot < note.slot + note.durationSlots + holdClearanceSlots;
    });
}

// While one hand holds, and until it is free again, the other plays only taps,
// which is what hold tails were trimmed for. That keeps build-ups' columns and
// ladders taps too.
bool isDuringHold(const Cluster& cluster, const std::vector<PlacedNote>& notes, double holdClearanceSlots) {
    return std::ranges::any_of(cluster, [&](size_t index) { return isHeldAt(notes[index].slot, notes, holdClearanceSlots); });
}

// Whether the notes hit around a slot, every chord member counted, fill the screen.
bool isCrowded(const std::vector<PlacedNote>& notes, int slot, const PagedGrid& grid) {
    const double reachSlots = (CO_VISIBLE_SEC / 2 / grid.beatPeriodSec) * SLOTS_PER_BEAT;
    size_t drawn = 0;

    for (const PlacedNote& note : notes) {
        if (std::abs(note.slot - slot) <= reachSlots) drawn += note.xs.size();
    }

    return drawn >= CROWDED_SCREEN_NOTES;
}

// Every hand's clusters that are not one column and come clear of any hold, on a crowded screen, earliest first.
std::vector<Cluster> crowdedClusters(const std::vector<PlacedNote>& notes, const PagedGrid& grid, double holdClearanceSlots) {
    std::vector<Cluster> clusters = handClusters(notes, Hand::Left, grid.turns);
    const std::vector<Cluster> right = handClusters(notes, Hand::Right, grid.turns);

    clusters.insert(clusters.end(), right.begin(), right.end());
    std::erase_if(clusters, [&](const Cluster& cluster) {
        if (isOneColumn(cluster, notes) || isDuringHold(cluster, notes, holdClearanceSlots)) return true;

        return std::ranges::none_of(cluster, [&](size_t index) { return isCrowded(notes, notes[index].slot, grid); });
    });
    std::ranges::stable_sort(clusters, {}, [](const Cluster& cluster) { return cluster.front(); });

    return clusters;
}

std::vector<Occupancy> othersOf(const std::vector<std::vector<Occupancy>>& footprints, const Cluster& cluster) {
    std::vector<Occupancy> others;

    for (size_t index = 0; index < footprints.size(); index++) {
        if (std::ranges::find(cluster, index) != cluster.end()) continue;

        others.insert(others.end(), footprints[index].begin(), footprints[index].end());
    }

    return others;
}

// Evenly in time along the line from the first position to the last, clamped where rounding at an edge leaves the playfield.
Shape straightened(const std::vector<int>& slots, const Shape& xs) {
    const double first = xs.front();
    const double last = xs.back();
    Shape line;

    for (const double progress : progressOf(slots)) {
        line.push_back(clampToPlayfield(first + (last - first) * progress));
    }

    return line;
}

bool canSlide(const std::vector<int>& slots, const Shape& xs, const PagedGrid& grid) {
    for (size_t index = 1; index < slots.size(); index++) {
        const double gapSec = (static_cast<double>(slots[index] - slots[index - 1]) / SLOTS_PER_BEAT) * grid.beatPeriodSec;

        if (std::abs(xs[index] - xs[index - 1]) > MAX_DRAG_SPEED * gapSec) return false;
    }

    return true;
}

PlacedNote dragThrough(const std::vector<int>& slots, const Shape& xs) {
    std::vector<DragNode> nodes;

    for (size_t index = 1; index < slots.size(); index++) {
        nodes.push_back(DragNode{slots[index], xs[index]});
    }

    return PlacedNote{slots.front(), NoteKind::Drag, {xs.front()}, 0, nodes};
}

std::optional<PlacedNote> shortDrag(
    const Cluster& cluster,
    const std::vector<PlacedNote>& notes,
    const std::vector<Occupancy>& others,
    const PagedGrid& grid) {
    std::vector<int> slots;
    Shape tapped;

    for (const size_t index : cluster) {
        slots.push_back(notes[index].slot);
        tapped.push_back(notes[index].xs.front());
    }

    const std::array<Shape, 2> shapes{straightened(slots, tapped), tapped};
    const auto shape = std::ranges::find_if(shapes, [&](const Shape& xs) {
        return canSlide(slots, xs, grid) && dragFits(slots, xs, grid, others);
    });

    if (shape == shapes.end()) {
        return std::nullopt;
    }

    return dragThrough(slots, *shape);
}

// Puts the drag in place of the cluster's taps, and its footprint in place of theirs.
void replaceCluster(
    const Cluster& cluster,
    const PlacedNote& drag,
    std::vector<std::optional<PlacedNote>>& chained,
    std::vector<std::vector<Occupancy>>& footprints,
    const PageTurns& turns) {
    for (const size_t index : cluster) {
        chained[index].reset();
        footprints[index].clear();
    }

    chained[cluster.front()] = drag;
    footprints[cluster.front()] = footprintOf(drag, turns);
}

}  // namespace

LayoutState newLayoutState(int songStyle) {
    return LayoutState{{}, {idleHand(), idleHand()}, {}, {}, 0, 0, songStyle, 0, {}};
}

std::vector<PlacedNote> placeEvents(const std::vector<NoteEvent>& events, const PagedGrid& grid, LayoutState& state) {
    std::vector<Motif> motifs;
    std::vector<PlacedNote> placed;

    for (const std::vector<NoteEvent>& halfBar : eventsByHalfBar(events, grid)) {
        const std::vector<PlacedNote> notes = placeHalfBar(halfBar, motifs, grid, state);

        placed.insert(placed.end(), notes.begin(), notes.end());
    }

    return placed;
}

void rememberPlaced(const PlacedNote& note, const PagedGrid& grid, LayoutState& state) {
    registerOccupancy(note, grid, state);
    pruneOccupancy(note.slot, grid, state);
}

bool placedFits(const PlacedNote& note, const PagedGrid& grid, const LayoutState& state) {
    const int endSlot = endSlotOf(note);
    const bool bodiesFit = std::ranges::all_of(note.xs, [&](double x) {
        return bodyFits(x, note.slot, endSlot, grid, state);
    });

    if (!bodiesFit) {
        return false;
    }

    return std::ranges::all_of(note.dragNodes, [&](const DragNode& node) {
        return isClear(node.x, SlotSpan{node.slot, node.slot}, CHAIN_HALF_WIDTH, grid, state.occupied);
    });
}

bool isOnRight(double x) {
    return x > CENTRE_X;
}

double mirroredX(double x) {
    return clampToPlayfield(1 - x);
}

std::vector<PlacedNote> chainCrowdedClusters(const std::vector<PlacedNote>& notes, const PagedGrid& grid, double holdClearanceSlots) {
    std::vector<std::vector<Occupancy>> footprints;
    std::vector<std::optional<PlacedNote>> chained(notes.begin(), notes.end());
    std::vector<PlacedNote> kept;

    for (const PlacedNote& note : notes) {
        footprints.push_back(footprintOf(note, grid.turns));
    }

    for (const Cluster& cluster : crowdedClusters(notes, grid, holdClearanceSlots)) {
        const std::optional<PlacedNote> drag = shortDrag(cluster, notes, othersOf(footprints, cluster), grid);

        if (drag) replaceCluster(cluster, *drag, chained, footprints, grid.turns);
    }

    for (std::optional<PlacedNote>& note : chained) {
        if (note) kept.push_back(std::move(*note));
    }

    return kept;
}

Hand buildUpHand(int slot, const PagedGrid& grid, int variation) {
    return homeHand(Voice::Low, slot, grid, variation);
}

std::optional<PlacedNote> reserveHold(const NoteEvent& event, Hand hand, const PagedGrid& grid, LayoutState& state) {
    const int endSlot = event.slot + event.durationSlots;
    const std::optional<double> x = nudged(edgeOf(hand), [&](double candidate) {
        return isInReach(candidate, hand) && bodyFits(candidate, event.slot, endSlot, grid, state);
    });

    if (!x) {
        return std::nullopt;
    }

    const PlacedNote note{event.slot, event.kind, {*x}, event.durationSlots, {}};

    claimHold(note, grid, state);

    return note;
}

bool reservePlaced(const PlacedNote& note, const PagedGrid& grid, LayoutState& state) {
    if (!placedFits(note, grid, state)) {
        return false;
    }

    claimHold(note, grid, state);

    return true;
}

}  // namespace synapse
