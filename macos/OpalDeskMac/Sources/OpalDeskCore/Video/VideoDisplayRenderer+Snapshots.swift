@preconcurrency import AVFoundation
import CoreGraphics
import CoreImage
@preconcurrency import CoreMedia
import Foundation
import VideoToolbox
import os

extension VideoDisplayRenderer {
    // MARK: - On-Demand VideoToolbox Decode Helpers

    /// Synchronously decodes a keyframe-anchored sequence of encoded `CMSampleBuffer`s via an ephemeral
    /// `VTDecompressionSession` and converts only the final decoded `CVPixelBuffer` into a `CGImage`.
    public static func decodeCGImage(
        from sampleBuffers: [CMSampleBuffer],
        formatDescription: CMVideoFormatDescription
    ) -> CGImage? {
        guard !sampleBuffers.isEmpty else { return nil }

        var session: VTDecompressionSession?
        let isAv1 = CMFormatDescriptionGetMediaSubType(formatDescription) == kCMVideoCodecType_AV1
        let specification: CFDictionary? = isAv1
            ? [kVTVideoDecoderSpecification_RequireHardwareAcceleratedVideoDecoder as String: true] as CFDictionary
            : nil
        let createStatus = VTDecompressionSessionCreate(
            allocator: kCFAllocatorDefault,
            formatDescription: formatDescription,
            decoderSpecification: specification,
            imageBufferAttributes: nil,
            outputCallback: nil,
            decompressionSessionOut: &session
        )
        guard createStatus == noErr, let decompressionSession = session else {
            OpalDeskLog.video.warning("VTDecompressionSessionCreate failed for screenshot: status=\(createStatus)")
            return nil
        }
        defer {
            VTDecompressionSessionWaitForAsynchronousFrames(decompressionSession)
            VTDecompressionSessionInvalidate(decompressionSession)
        }

        let latestPixelBuffer = OSAllocatedUnfairLock<PixelBufferBox>(initialState: PixelBufferBox())

        for (index, sampleBuffer) in sampleBuffers.enumerated() {
            var infoFlags = VTDecodeInfoFlags()
            let decodeStatus = VTDecompressionSessionDecodeFrame(
                decompressionSession,
                sampleBuffer: sampleBuffer,
                flags: [],
                infoFlagsOut: &infoFlags
            ) { status, _, imageBuffer, _, _ in
                guard status == noErr, let pixelBuffer = imageBuffer else { return }
                let boxed = PixelBufferBox(buffer: pixelBuffer)
                latestPixelBuffer.withLock { $0 = boxed }
            }
            if decodeStatus != noErr {
                OpalDeskLog.video.warning("VTDecompressionSessionDecodeFrame failed at index=\(index): status=\(decodeStatus)")
            }
        }

        VTDecompressionSessionWaitForAsynchronousFrames(decompressionSession)
        guard let finalBuffer = latestPixelBuffer.withLock({ $0 }).buffer else {
            return nil
        }
        return makeCGImage(from: finalBuffer)
    }

    /// Converts a decoded `CVPixelBuffer` into a `CGImage` using VideoToolbox with a CoreImage fallback.
    public static func makeCGImage(from pixelBuffer: CVPixelBuffer) -> CGImage? {
        var cgImage: CGImage?
        let status = VTCreateCGImageFromCVPixelBuffer(pixelBuffer, options: nil, imageOut: &cgImage)
        if status == noErr, let cgImage {
            return cgImage
        }
        let ciImage = CIImage(cvPixelBuffer: pixelBuffer)
        let context = CIContext(options: nil)
        return context.createCGImage(ciImage, from: ciImage.extent)
    }
}
