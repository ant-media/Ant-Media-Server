package org.webrtc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

/**
 * Also advertises H.264 Baseline (4200xx) for receiving wherever Constrained Baseline
 * (42e0xx) is supported. libwebrtc treats them as different profiles and rejects the video
 * section of offers from encoders, such as the Kiloview RE-3, that only offer 42001f.
 */
class BaselineH264DecoderFactory implements VideoDecoderFactory {

  private static final String BASELINE = "4200";

  private final VideoDecoderFactory delegate;

  BaselineH264DecoderFactory(VideoDecoderFactory delegate) {
    this.delegate = delegate;
  }

  @Nullable
  @Override
  public VideoDecoder createDecoder(VideoCodecInfo info) {
    return delegate.createDecoder(info);
  }

  @Override
  public VideoCodecInfo[] getSupportedCodecs() {
    List<VideoCodecInfo> codecs = new ArrayList<>(Arrays.asList(delegate.getSupportedCodecs()));
    for (VideoCodecInfo codec : delegate.getSupportedCodecs()) {
      String profile = codec.params.get(VideoCodecInfo.H264_FMTP_PROFILE_LEVEL_ID);
      if ("H264".equalsIgnoreCase(codec.name) && profile != null
          && profile.startsWith(VideoCodecInfo.H264_PROFILE_CONSTRAINED_BASELINE)) {
        Map<String, String> params = new HashMap<>(codec.params);
        params.put(VideoCodecInfo.H264_FMTP_PROFILE_LEVEL_ID, BASELINE + profile.substring(4));
        VideoCodecInfo baseline = new VideoCodecInfo(codec.name, params);
        if (!codecs.contains(baseline)) {
          codecs.add(baseline); // appended, so the existing preference order is unchanged
        }
      }
    }
    return codecs.toArray(new VideoCodecInfo[0]);
  }
}
