#pragma once

#include <vector>

namespace synapse {

// In-place radix-2 Cooley-Tukey FFT over separate real and imaginary arrays.
class FastFourierTransform {
public:
    // Throws std::invalid_argument unless size is a power of two of at least 2.
    explicit FastFourierTransform(int size);

    void forward(std::vector<float>& real, std::vector<float>& imaginary) const;

    // Magnitude of bins 0..size/2, which is all a real input carries.
    void magnitudes(
        const std::vector<float>& real,
        const std::vector<float>& imaginary,
        std::vector<float>& into) const;

private:
    void fillTwiddleTables();
    void applyBitReversalPermutation(std::vector<float>& real, std::vector<float>& imaginary) const;
    void runButterflyStage(std::vector<float>& real, std::vector<float>& imaginary, int halfSize) const;
    void runButterflyBlock(
        std::vector<float>& real,
        std::vector<float>& imaginary,
        int blockStart,
        int halfSize) const;

    int size_;
    std::vector<unsigned int> reversedIndices_;
    std::vector<float> cosineTable_;
    std::vector<float> sineTable_;
};

}  // namespace synapse
