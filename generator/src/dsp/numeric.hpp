#pragma once

#include <cmath>
#include <vector>

namespace synapse::dsp {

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

// Result takes the sign of the divisor, unlike std::fmod.
inline double floorModulo(double value, double divisor) {
    return std::fmod(std::fmod(value, divisor) + divisor, divisor);
}

template <typename Element>
int countOf(const std::vector<Element>& values) {
    return static_cast<int>(values.size());
}

// Sums in double and stores once, so a float accumulator rounds the same way
// a double expression stored into a float array does.
inline void addInto(float& target, double amount) {
    target = static_cast<float>(target + amount);
}

}  // namespace synapse::dsp
