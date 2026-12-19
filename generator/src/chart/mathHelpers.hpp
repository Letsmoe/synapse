#pragma once

#include <cmath>

namespace synapse::detail {

// Rounds halves toward positive infinity, so -2.5 becomes -2 as in
// ECMAScript's Math.round; std::round would give -3.
inline double roundHalfUp(double value) {
    const double floored = std::floor(value);

    if (value - floored >= 0.5) {
        return floored + 1;
    }

    return floored;
}

inline int roundHalfUpToInt(double value) {
    return static_cast<int>(roundHalfUp(value));
}

inline double signOf(double value) {
    if (value > 0) {
        return 1;
    }

    if (value < 0) {
        return -1;
    }

    return 0;
}

// Result takes the sign of the divisor, unlike std::fmod.
inline double positiveModulo(double value, double divisor) {
    return std::fmod(std::fmod(value, divisor) + divisor, divisor);
}

}  // namespace synapse::detail
