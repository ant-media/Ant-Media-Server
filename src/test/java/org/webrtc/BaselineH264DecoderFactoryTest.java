package org.webrtc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.antmedia.test.UnitTestBase;

@Tag("fast")
public class BaselineH264DecoderFactoryTest extends UnitTestBase<BaselineH264DecoderFactory> {

  private static VideoCodecInfo[] wrap(VideoCodecInfo... codecs) {
    return new BaselineH264DecoderFactory(new VideoDecoderFactory() {
      @Override
      public VideoDecoder createDecoder(VideoCodecInfo info) {
        return null;
      }

      @Override
      public VideoCodecInfo[] getSupportedCodecs() {
        return codecs;
      }
    }).getSupportedCodecs();
  }

  @Test
  public void addsBaselineOnceAfterExistingCodecs() {
    VideoCodecInfo constrained = new VideoCodecInfo("H264", H264Utils.getDefaultH264Params(false));
    VideoCodecInfo vp8 = new VideoCodecInfo("VP8", new HashMap<>());

    VideoCodecInfo[] result = wrap(constrained, vp8, constrained);

    assertThat(result).hasSize(4).startsWith(constrained, vp8, constrained);
    assertThat(result[3].params)
        .containsEntry("profile-level-id", "42001f")
        .containsEntry("packetization-mode", "1");
    assertThat(constrained.params).containsEntry("profile-level-id", "42e01f");
  }

  @Test
  public void leavesOtherCodecsAlone() {
    VideoCodecInfo vp8 = new VideoCodecInfo("VP8", new HashMap<>());
    VideoCodecInfo high = new VideoCodecInfo("H264", H264Utils.getDefaultH264Params(true));

    assertThat(wrap(vp8, high)).containsExactly(vp8, high);
  }

  @Test
  public void builderWrapsDecoderFactory() {
    assertThat(PeerConnectionFactory.builder().setVideoDecoderFactory(new SoftwareVideoDecoderFactory()))
        .extracting("videoDecoderFactory")
        .isInstanceOf(BaselineH264DecoderFactory.class);
    assertThat(PeerConnectionFactory.builder().setVideoDecoderFactory(null))
        .extracting("videoDecoderFactory")
        .isNull();
  }
}
