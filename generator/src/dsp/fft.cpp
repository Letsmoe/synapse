#include "dsp/fft.hpp"

#include <bit>
#include <cmath>
#include <numbers>
#include <stdexcept>
#include <string>
#include <utility>

namespace synapse {
namespace {

unsigned int reverseBits(unsigned int value, int bitCount) {
    unsigned int reversed = 0;

    for (int bit = 0; bit < bitCount; bit++) {
        reversed = (reversed << 1) | ((value >> bit) & 1u);
    }

    return reversed;
}

std::vector<unsigned int> buildBitReversalTable(int size, int bitCount) {
    std::vector<unsigned int> table(size);

    for (int index = 0; index < size; index++) {
        table[index] = reverseBits(static_cast<unsigned int>(index), bitCount);
    }

    return table;
}

bool isPowerOfTwo(int size) {
    return size >= 2 && (size & (size - 1)) == 0;
}

}  // namespace

FastFourierTransform::FastFourierTransform(int size) : size_(size) {
    if (!isPowerOfTwo(size)) {
        throw std::invalid_argument("FFT size must be a power of two, got " + std::to_string(size));
    }

    const int bitCount = std::countr_zero(static_cast<unsigned int>(size));

    reversedIndices_ = buildBitReversalTable(size, bitCount);
    cosineTable_.assign(size / 2, 0.0f);
    sineTable_.assign(size / 2, 0.0f);

    fillTwiddleTables();
}

void FastFourierTransform::forward(std::vector<float>& real, std::vector<float>& imaginary) const {
    applyBitReversalPermutation(real, imaginary);

    for (int halfSize = 1; halfSize < size_; halfSize *= 2) {
        runButterflyStage(real, imaginary, halfSize);
    }
}

void FastFourierTransform::magnitudes(
    const std::vector<float>& real,
    const std::vector<float>& imaginary,
    std::vector<float>& into) const {
    for (int bin = 0; bin <= size_ / 2; bin++) {
        into[bin] = static_cast<float>(std::hypot(static_cast<double>(real[bin]), static_cast<double>(imaginary[bin])));
    }
}

void FastFourierTransform::fillTwiddleTables() {
    for (int index = 0; index < size_ / 2; index++) {
        const double angle = (-2 * std::numbers::pi * index) / size_;

        cosineTable_[index] = static_cast<float>(std::cos(angle));
        sineTable_[index] = static_cast<float>(std::sin(angle));
    }
}

void FastFourierTransform::applyBitReversalPermutation(
    std::vector<float>& real,
    std::vector<float>& imaginary) const {
    for (int index = 0; index < size_; index++) {
        const int target = static_cast<int>(reversedIndices_[index]);

        if (target <= index) {
            continue;
        }

        std::swap(real[index], real[target]);
        std::swap(imaginary[index], imaginary[target]);
    }
}

void FastFourierTransform::runButterflyStage(
    std::vector<float>& real,
    std::vector<float>& imaginary,
    int halfSize) const {
    const int blockSize = halfSize * 2;

    for (int blockStart = 0; blockStart < size_; blockStart += blockSize) {
        runButterflyBlock(real, imaginary, blockStart, halfSize);
    }
}

void FastFourierTransform::runButterflyBlock(
    std::vector<float>& real,
    std::vector<float>& imaginary,
    int blockStart,
    int halfSize) const {
    const int twiddleStride = size_ / (2 * halfSize);

    for (int offset = 0; offset < halfSize; offset++) {
        const int twiddle = offset * twiddleStride;
        const double cosine = cosineTable_[twiddle];
        const double sine = sineTable_[twiddle];
        const int top = blockStart + offset;
        const int bottom = top + halfSize;
        const double rotatedReal = real[bottom] * cosine - imaginary[bottom] * sine;
        const double rotatedImaginary = real[bottom] * sine + imaginary[bottom] * cosine;

        real[bottom] = static_cast<float>(real[top] - rotatedReal);
        imaginary[bottom] = static_cast<float>(imaginary[top] - rotatedImaginary);
        real[top] = static_cast<float>(real[top] + rotatedReal);
        imaginary[top] = static_cast<float>(imaginary[top] + rotatedImaginary);
    }
}

}  // namespace synapse
