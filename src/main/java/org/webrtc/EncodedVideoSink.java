package org.webrtc;

/**
 * Receives the encoded frames of a remote video track, see VideoTrack.addEncodedSink().
 */
public interface EncodedVideoSink {
  /**
   * Called on the track's decoding thread for each frame passed to the decoder. Frames the
   * decoder does not get are not delivered either: after a decoding error or a dropped frame,
   * delta frames resume with the next key frame. Requires the SSRC to be signaled in the remote
   * description.
   *
   * The frame buffer is a direct buffer copy owned by the callee and managed by the Java heap, so
   * it is safe to keep. captureTimeNs carries the render time, the same clock as
   * VideoFrame.getTimestampNs() of the decoded frames of this track. encodedWidth and
   * encodedHeight may be 0 for delta frames.
   *
   * Decoding waits for this method, so it must return quickly. It must not call back into the
   * track or its peer connection, and must not wait for a thread that does, because that
   * deadlocks.
   */
  void onEncodedFrame(EncodedImage frame, VideoCodecType codecType);
}
