/*
 *  Copyright 2013 The WebRTC project authors. All Rights Reserved.
 *
 *  Use of this source code is governed by a BSD-style license
 *  that can be found in the LICENSE file in the root of the source
 *  tree. An additional intellectual property rights grant can be found
 *  in the file PATENTS.  All contributing project authors may
 *  be found in the AUTHORS file in the root of the source tree.
 */

package org.webrtc;

import java.nio.ByteBuffer;
import java.util.IdentityHashMap;

/** Java version of VideoTrackInterface. */
public class VideoTrack extends MediaStreamTrack {
  private final IdentityHashMap<VideoSink, Long> sinks = new IdentityHashMap<VideoSink, Long>();
  private final IdentityHashMap<EncodedVideoSink, Long> encodedSinks =
      new IdentityHashMap<EncodedVideoSink, Long>();

  public VideoTrack(long nativeTrack) {
    super(nativeTrack);
  }

  /**
   * Adds a VideoSink to the track.
   *
   * A track can have any number of VideoSinks. VideoSinks will replace
   * renderers. However, converting old style texture frames will involve costly
   * conversion to I420 so it is not recommended to upgrade before all your
   * sources produce VideoFrames.
   */
  public synchronized void addSink(VideoSink sink) {
    if (sink == null) {
      throw new IllegalArgumentException("The VideoSink is not allowed to be null");
    }
    // We allow calling addSink() with the same sink multiple times. This is similar to the C++
    // VideoTrack::AddOrUpdateSink().
    if (!sinks.containsKey(sink)) {
      final long nativeSink = nativeWrapSink(sink);
      sinks.put(sink, nativeSink);
      nativeAddSink(getNativeMediaStreamTrack(), nativeSink);
    }
  }

  /**
   * Removes a VideoSink from the track.
   *
   * If the VideoSink was not attached to the track, this is a no-op.
   */
  public synchronized void removeSink(VideoSink sink) {
    final Long nativeSink = sinks.remove(sink);
    if (nativeSink != null) {
      nativeRemoveSink(getNativeMediaStreamTrack(), nativeSink);
      nativeFreeSink(nativeSink);
    }
  }

  /**
   * Adds an EncodedVideoSink that receives the encoded frames of this track in parallel with
   * decoding. Adding the first one also requests a key frame. Adding the same sink multiple
   * times is a no-op.
   *
   * @throws IllegalStateException if the track is not remote. Only remote tracks have encoded
   *     output.
   */
  public synchronized void addEncodedSink(EncodedVideoSink sink) {
    if (sink == null) {
      throw new IllegalArgumentException("The EncodedVideoSink is not allowed to be null");
    }
    if (!encodedSinks.containsKey(sink)) {
      if (!nativeIsRemote(getNativeMediaStreamTrack())) {
        throw new IllegalStateException("Only remote tracks have encoded output");
      }
      final long nativeSink = nativeWrapEncodedSink(sink);
      encodedSinks.put(sink, nativeSink);
      nativeAddEncodedSink(getNativeMediaStreamTrack(), nativeSink);
    }
  }

  /**
   * Removes an EncodedVideoSink from the track.
   *
   * If the EncodedVideoSink was not attached to the track, this is a no-op. Otherwise this blocks
   * until a callback in flight has returned, so it must not be called from inside
   * EncodedVideoSink.onEncodedFrame().
   */
  public synchronized void removeEncodedSink(EncodedVideoSink sink) {
    final Long nativeSink = encodedSinks.remove(sink);
    if (nativeSink != null) {
      nativeRemoveEncodedSink(getNativeMediaStreamTrack(), nativeSink);
      nativeFreeEncodedSink(nativeSink);
    }
  }

  /**
   * Asks the remote sender for a key frame. Has no effect on a track that is not remote.
   */
  public synchronized void generateKeyFrame() {
    nativeGenerateKeyFrame(getNativeMediaStreamTrack());
  }

  @Override
  public synchronized void dispose() {
    for (long nativeSink : sinks.values()) {
      nativeRemoveSink(getNativeMediaStreamTrack(), nativeSink);
      nativeFreeSink(nativeSink);
    }
    sinks.clear();
    for (long nativeSink : encodedSinks.values()) {
      nativeRemoveEncodedSink(getNativeMediaStreamTrack(), nativeSink);
      nativeFreeEncodedSink(nativeSink);
    }
    encodedSinks.clear();
    super.dispose();
  }

  /** Returns a pointer to webrtc::VideoTrackInterface. */
  long getNativeVideoTrack() {
    return getNativeMediaStreamTrack();
  }

  // The buffer wraps native memory that is valid only during this call.
  @CalledByNativeUnchecked
  private static void dispatchEncodedFrame(EncodedVideoSink sink, ByteBuffer buffer,
      String codecName, boolean isKeyFrame, int width, int height, int rotation,
      long renderTimeNs) {
    final ByteBuffer copy = ByteBuffer.allocateDirect(buffer.remaining());
    copy.put(buffer);
    copy.flip();
    final EncodedImage frame =
        EncodedImage.builder()
            .setBuffer(copy, null)
            .setEncodedWidth(width)
            .setEncodedHeight(height)
            .setCaptureTimeNs(renderTimeNs)
            .setFrameType(isKeyFrame ? EncodedImage.FrameType.VideoFrameKey
                                     : EncodedImage.FrameType.VideoFrameDelta)
            .setRotation(rotation)
            .createEncodedImage();
    sink.onEncodedFrame(frame, VideoCodecType.valueOf(codecName));
  }

  private static native void nativeAddSink(long track, long nativeSink);
  private static native void nativeRemoveSink(long track, long nativeSink);
  private static native long nativeWrapSink(VideoSink sink);
  private static native void nativeFreeSink(long sink);
  private static native void nativeAddEncodedSink(long track, long nativeSink);
  private static native void nativeRemoveEncodedSink(long track, long nativeSink);
  private static native long nativeWrapEncodedSink(EncodedVideoSink sink);
  private static native void nativeFreeEncodedSink(long sink);
  private static native boolean nativeIsRemote(long track);
  private static native void nativeGenerateKeyFrame(long track);
}
