package io.antmedia.muxer.parser;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HexFormat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.antmedia.test.UnitTestBase;

/**
 * SPS vectors are taken from 1920x1080 (and 720x576) streams encoded by libx264.
 * The frame cropping offsets of an SPS are in CropUnitX / CropUnitY units (H.264 7.4.2.1.1),
 * which depend on the chroma format and on frame_mbs_only_flag.
 */
@Tag("fast")
class SPSParserTest extends UnitTestBase<SPSParser> {

	private static SPSParser parse(String spsHex) {
		byte[] annexb = HexFormat.of().parseHex("00000001" + spsHex);
		return new SPSParser(annexb, 5);
	}

	@Test
	void progressive420WithBottomCrop() {
		SPSParser parser = parse("6742c028da01e0089f97011000000300100000030320f1832a");
		assertThat(parser.getWidth()).isEqualTo(1920);
		assertThat(parser.getHeight()).isEqualTo(1080);
	}

	@Test
	void interlaced420WithBottomCrop() {
		SPSParser parser = parse("674d4028f403c0227ef011000003000100000300321f162ea0");
		assertThat(parser.getWidth()).isEqualTo(1920);
		assertThat(parser.getHeight()).isEqualTo(1080);
	}

	@Test
	void interlaced420WithoutCrop() {
		SPSParser parser = parse("674d401ef405a126c044000003000400000300c87c50aa80");
		assertThat(parser.getWidth()).isEqualTo(720);
		assertThat(parser.getHeight()).isEqualTo(576);
	}

	@Test
	void interlaced422WithBottomCrop() {
		SPSParser parser = parse("677a0028bce8078044fcb8088000000300800000190f8b1750");
		assertThat(parser.getWidth()).isEqualTo(1920);
		assertThat(parser.getHeight()).isEqualTo(1080);
	}

	@Test
	void progressive444WithBottomCrop() {
		SPSParser parser = parse("67f40028919680780227e27011000003000100000300320f1832a0");
		assertThat(parser.getWidth()).isEqualTo(1920);
		assertThat(parser.getHeight()).isEqualTo(1080);
	}

	@Test
	void interlaced444WithBottomCrop() {
		SPSParser parser = parse("67f40028919d00f0089f97011000000300100000030321f162ea");
		assertThat(parser.getWidth()).isEqualTo(1920);
		assertThat(parser.getHeight()).isEqualTo(1080);
	}
}
