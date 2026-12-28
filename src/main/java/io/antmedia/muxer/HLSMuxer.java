package io.antmedia.muxer;

import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avformat.avformat_alloc_output_context2;
import static org.bytedeco.ffmpeg.global.avutil.*;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import com.google.common.annotations.VisibleForTesting;
import com.google.gson.JsonObject;
import io.antmedia.websocket.WebSocketConstants;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;

import org.bytedeco.ffmpeg.avcodec.*;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avutil.AVRational;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Loader;
import org.red5.server.api.scope.IScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.antmedia.EncoderSettings;
import io.antmedia.storage.StorageClient;
import io.vertx.core.Vertx;

public class HLSMuxer extends Muxer  {


	public static final String SEI_USER_DATA = "sei_user_data";

	private static final String LETTER_DOT = ".";
	public static final String TS_EXTENSION = "ts";
	public static final String FMP4_EXTENSION = "fmp4";

	public static final String HLS_SEGMENT_TYPE_MPEGTS = "mpegts";
	public static final String HLS_SEGMENT_TYPE_FMP4 = "fmp4";

	public static final String HLS_FILES_REGEX_MATCHER = "(\\d{9}\\.(ts|fmp4)|\\d+\\.vtt|\\.m3u8)$";
	private static final String VARIANT_AUDIO_GROUP = "audio";

	public static final long BANDWIDTH_STEP = 500000;
	public static final int BANDWIDTH_HEADROOM_PERCENT = 15;


	protected static Logger logger = LoggerFactory.getLogger(HLSMuxer.class);
	private String  hlsListSize = "20";
	private String hlsTime = "5";
	private String hlsPlayListType = null;
	private int startIndex = 1;


	private boolean deleteFileOnExit = true;
	private String hlsFlags;

	private String segmentInitFilename;

	private String hlsEncryptionKeyInfoFile = null;

	protected StorageClient storageClient = null;
	private String s3StreamsFolderPath = "streams";
	private boolean uploadHLSToS3 = true;
	private String segmentFilename;

	/**
	 * HLS Segment Type. It can be "mpegts" or "fmp4"
	 * 
	 * Note: The generated M3U8 for HEVC can be playable when it's fmp4 
	 * It's not playable when it's mpegts
	 */
	private String hlsSegmentType = HLS_SEGMENT_TYPE_MPEGTS;

	private String httpEndpoint;
	public static final int S3_CONSTANT = 0b010;

	//TODO: make this configurable
	private int id3StreamIndex = 2;
	private AVPacket id3DataPkt;

	private boolean id3Enabled = false;

	private ByteBuffer pendingSEIData;

	private AVPacket tmpPacketForSEI;

	private String segmentFileNameSuffix;
	private boolean variantStreamMappingEnabled;
	private final WebVttPlaylistManager webVttPlaylistManager = new WebVttPlaylistManager();

	private long stableBandwidthBps;



	public HLSMuxer(Vertx vertx, StorageClient storageClient, String s3StreamsFolderPath, int uploadExtensionsToS3, String httpEndpoint, boolean addDateTimeToResourceName) {
		super(vertx);
		this.storageClient = storageClient;

		if((S3_CONSTANT & uploadExtensionsToS3) == 0){
			uploadHLSToS3 = false;
		}

		extension = ".m3u8";
		format = "hls";
		firstKeyFrameReceived = false;

		firstAudioDts = -1;
		firstVideoDts = -1;

		this.s3StreamsFolderPath  = s3StreamsFolderPath;
		this.httpEndpoint = httpEndpoint;
		setAddDateTimeToSourceName(addDateTimeToResourceName);
	}

	public void setHlsParameters(String hlsListSize, String hlsTime, String hlsPlayListType, String hlsFlags, 
			String hlsEncryptionKeyInfoFile, String hlsSegmentType) 
	{
		if (hlsListSize != null && !hlsListSize.isEmpty()) {
			this.hlsListSize = hlsListSize;
		}

		if (hlsTime != null && !hlsTime.isEmpty()) {
			this.hlsTime = hlsTime;
		}

		if (hlsPlayListType != null && !hlsPlayListType.isEmpty()) {
			this.hlsPlayListType = hlsPlayListType;
		}

		if (hlsFlags != null && !hlsFlags.isEmpty()) {
			this.hlsFlags = hlsFlags;
		}
		else {
			this.hlsFlags = "";
		}
		if (hlsEncryptionKeyInfoFile != null && !hlsEncryptionKeyInfoFile.isEmpty()) {
			this.hlsEncryptionKeyInfoFile = hlsEncryptionKeyInfoFile;
		}

		if (StringUtils.isNotBlank(hlsSegmentType)) {
			this.hlsSegmentType = hlsSegmentType;
		}

	}

	/**
	 * {@inheritDoc}
	 */
	public void init(IScope scope, String name, int resolutionHeight, String subFolder, int bitrate) {
		if (!isInitialized) {

			super.init(scope, name, resolutionHeight, subFolder, bitrate);

			streamId = name;
			this.subFolder = subFolder;
			options.put("hls_list_size", hlsListSize);
			options.put("hls_time", hlsTime);

			if(hlsEncryptionKeyInfoFile != null) {
				options.put("hls_key_info_file", hlsEncryptionKeyInfoFile);
			}

			logger.info("hls time:{}, hls list size:{} hls playlist type:{} for stream:{}", hlsTime, hlsListSize, this.hlsPlayListType, streamId);

			if (StringUtils.isNotBlank(httpEndpoint)) {
				segmentFilename = httpEndpoint;
				segmentFilename += !segmentFilename.endsWith(File.separator) ? File.separator : "";
				segmentFilename += (this.subFolder != null ? subFolder : "");
				segmentFilename += !segmentFilename.endsWith(File.separator) ? File.separator : "";
				segmentFilename += initialResourceNameWithoutExtension;
			} else {
				segmentFilename = file.getParentFile().toString();
				segmentFilename += !segmentFilename.endsWith(File.separator) ? File.separator : "";
				segmentFilename += initialResourceNameWithoutExtension;
			}

			segmentFileNameSuffix = getAppSettings().getHlsSegmentFileSuffixFormat();

			if(segmentFileNameSuffix.contains("%s") || segmentFileNameSuffix.contains("%Y") || segmentFileNameSuffix.contains("%m")) {
				options.put("strftime", "1");
			}

			segmentFilename += getAppSettings().getHlsSegmentFileSuffixFormat();

			//remove double slashes with single slash because it may cause problems
			segmentFilename = replaceDoubleSlashesWithSingleSlash(segmentFilename);

			segmentFilename += LETTER_DOT;
			options.put("hls_segment_type", hlsSegmentType);
			if (HLS_SEGMENT_TYPE_FMP4.equals(hlsSegmentType)) {

				segmentInitFilename = initialResourceNameWithoutExtension + "_" + System.currentTimeMillis() + "_init.mp4";
				options.put("hls_fmp4_init_filename", segmentInitFilename);
				segmentFilename += FMP4_EXTENSION;
			} else { //if it's mpegts
				segmentFilename += TS_EXTENSION;
			}


			options.put("hls_segment_filename", segmentFilename);

			if (hlsPlayListType != null && (hlsPlayListType.equals("event") || hlsPlayListType.equals("vod"))) 
			{
				options.put("hls_playlist_type", hlsPlayListType);
			}

			if (this.hlsFlags != null && !this.hlsFlags.isEmpty()) {
				options.put("hls_flags", this.hlsFlags);
			}
			
			options.put("start_number", ""+startIndex);

			webVttPlaylistManager.configureOutput(file, initialResourceNameWithoutExtension, streamId);
			webVttPlaylistManager.initializePlaylists();


			tmpPacketForSEI = avcodec.av_packet_alloc();
			isInitialized = true;
		}

	}

	@Override
	public String getOutputURL() 
	{
		if (StringUtils.isNotBlank(httpEndpoint))
		{
			return replaceDoubleSlashesWithSingleSlash(httpEndpoint + File.separator + (this.subFolder != null ? subFolder : "") + File.separator + initialResourceNameWithoutExtension  + extension);
		}
		return super.getOutputURL();
	}

	public AVFormatContext getOutputFormatContext() {
		if (outputFormatContext == null) {

			outputFormatContext= new AVFormatContext(null);
			int ret = avformat_alloc_output_context2(outputFormatContext, null, format, getOutputURL());
			if (ret < 0) {
				logger.info("Could not create output context for {}",  getOutputURL());
				return null;
			}
		}
		return outputFormatContext;
	}

	@Override
	public boolean isCodecSupported(int codecId) {
		return (codecId == AV_CODEC_ID_H264 
					|| codecId == AV_CODEC_ID_AAC  
					|| codecId == AV_CODEC_ID_MP3  
					|| codecId == AV_CODEC_ID_H265 
					|| codecId == AV_CODEC_ID_AC3);
	}

	@Override
	protected boolean checkToDropPacket(AVPacket pkt, int codecType) {
		if (webVttPlaylistManager.containsTrack(pkt.stream_index()) && codecType == AVMEDIA_TYPE_DATA) {
			return true;
		}
		return super.checkToDropPacket(pkt, codecType);
	}

	@Override
	public synchronized void writePacket(AVPacket pkt, AVRational inputTimebase, AVRational outputTimebase, int codecType)
	{

		if (codecType == AVMEDIA_TYPE_VIDEO && pendingSEIData != null) {

			logger.info("sei data size:{} for streamId:{}", pendingSEIData.limit(), streamId);

			//inject SEI NAL Unit
			pendingSEIData.rewind();
			int newPacketSize = pkt.size() + pendingSEIData.limit();

			av_packet_ref(tmpPacketForSEI, pkt);
			tmpPacketForSEI.position(0);

			ByteBuffer packetbuffer = ByteBuffer.allocateDirect(newPacketSize);

			packetbuffer.put(pendingSEIData);
			packetbuffer.put(pkt.data().position(0).limit(pkt.size()).asByteBuffer());

			packetbuffer.position(0);

			tmpPacketForSEI.data(new BytePointer(packetbuffer));
			tmpPacketForSEI.data().position(0).limit(newPacketSize);
			tmpPacketForSEI.size(packetbuffer.limit());			

			pendingSEIData = null;

			super.writePacket(tmpPacketForSEI, inputTimebase, outputTimebase, codecType);

			av_packet_unref(tmpPacketForSEI);

		} 
		else {
			super.writePacket(pkt, inputTimebase, outputTimebase, codecType);
		}
		if (codecType == AVMEDIA_TYPE_VIDEO && webVttPlaylistManager.hasTracks()) {
			webVttPlaylistManager.synchronizeChangedPlaylists();
		}

	}

	/**
	 * We write metadata as ID3 tag for HLS Muxer
	 */
	@Override
	public synchronized void writeMetaData(String data, long dts) {
		addID3Data(data);
	}


	public static byte[] convertIntToID3v2TagSize(int size) {
		byte[] tagSizeBytes = new byte[4];
		tagSizeBytes[0] = (byte) ((size >> 21) & 0x7F);
		tagSizeBytes[1] = (byte) ((size >> 14) & 0x7F);
		tagSizeBytes[2] = (byte) ((size >> 7) & 0x7F);
		tagSizeBytes[3] = (byte) (size & 0x7F);
		return tagSizeBytes;
	}

	public synchronized void addID3Data(String data) {
		int frameSizeWithoutFrameHeader = data.length() + 3; // TXXX frame size, 3 is for encoding (1), description (1) and end of string (1) (https://id3.org/id3v2.3.0#User_defined_text_information_frame)
		int tagSize = frameSizeWithoutFrameHeader + 10; // 10 is for frame header which is "TXXX" frame id (4), frame size info(4) and frame flags (2)  (https://id3.org/id3v2.3.0#ID3v2_frame_overview)
		int id3ContentSize = tagSize + 10; // 10 is for ID3 header which is "ID3" (3), version (2), flags (1) and size info(4) (https://id3.org/id3v2.3.0#ID3v2_header)

		ByteBuffer byteBuffer = ByteBuffer.allocate(id3ContentSize);

		logger.debug("Adding ID3 data: {} lenght:{} to streamId:{} endpoint:{}", data, data.length(), byteBuffer.capacity(), streamId, getOutputURL());

		// ID3 header (https://id3.org/id3v2.3.0#ID3v2_header)
		byteBuffer.put("ID3".getBytes());
		byteBuffer.put(new byte[]{0x03, 0x00}); // version
		byteBuffer.put((byte) 0x00); // flags

		byteBuffer.put(convertIntToID3v2TagSize(tagSize)); // size

		// TXXX frame header (https://id3.org/id3v2.3.0#ID3v2_frame_overview)
		byteBuffer.put("TXXX".getBytes()); // frame id
		byteBuffer.putInt(frameSizeWithoutFrameHeader); // frame size without frame header
		byteBuffer.put(new byte[]{0x00, 0x00}); // frame flags

		//TXXX frame content (https://id3.org/id3v2.3.0#User_defined_text_information_frame)
		byteBuffer.put((byte) 0x03); // encoding
		byteBuffer.put((byte) 0x00); // description 00
		byteBuffer.put(data.getBytes()); // description
		byteBuffer.put((byte) 0x00); // end of string

		byteBuffer.rewind();

		writeID3Packet(byteBuffer);
	}

	public synchronized void writeID3Packet(ByteBuffer data)
	{
		if (!id3Enabled) {
			logger.info("ID3 tag is disabled for stream:{}", streamId);
			return;
		}
		//use the last send video pts as the pts of data
		long pts = getLastPts();
		id3DataPkt.pts(pts);
		id3DataPkt.dts(pts);
		id3DataPkt.stream_index(id3StreamIndex);

		id3DataPkt.data(new BytePointer(data));
		id3DataPkt.size(data.limit());
		id3DataPkt.position(0);

		writeDataFrame(id3DataPkt, getOutputFormatContext());
	}

	@Override
	public synchronized boolean prepareIO() {
		// Variant HLS needs the output URL changed before FFmpeg opens IO. The
		// header consumes var_stream_map later, but prepareIO opens the target
		// playlist, so configure both the URL and HLS options here first.
		configureVariantStreamMappingIfRequired();
		return super.prepareIO();
	}

	@Override
	public boolean writeHeader() {
		configureVariantStreamMappingIfRequired();
		createID3StreamIfRequired();
		boolean result = super.writeHeader();
		if (result && webVttPlaylistManager.hasTracks()) {
			if (variantStreamMappingEnabled) {
				webVttPlaylistManager.attachToVariantMasterPlaylist();
			}
			else {
				webVttPlaylistManager.writeWebVttMasterPlaylist();
			}
		}
		return result;
	}

	public void setWebVttTracks(Collection<WebVttTrack> tracks) {
		webVttPlaylistManager.configureOutput(file, initialResourceNameWithoutExtension, streamId);
		webVttPlaylistManager.setWebVttTracks(tracks);
	}

	public void addWebVttTrack(WebVttTrack track) {
		webVttPlaylistManager.configureOutput(file, initialResourceNameWithoutExtension, streamId);
		webVttPlaylistManager.addWebVttTrack(track);
	}

	public synchronized void writeWebVttCue(int inputStreamIndex, WebVttCue cue) {
		if (isRunning.get()) {
			webVttPlaylistManager.writeWebVttCue(inputStreamIndex, cue);
		}
	}
	
	public void configureVariantStreamMappingIfRequired() {
		AVFormatContext context = getOutputFormatContext();
		if (context == null || variantStreamMappingEnabled) {
			return;
		}
		
		int videoStreamCount = 0;
		List<Optional<String>> audioLanguages = new ArrayList<>();
		for (int i = 0; i < context.nb_streams(); i++) {
			int codecType = context.streams(i).codecpar().codec_type();
			if (codecType == AVMEDIA_TYPE_VIDEO) {
				videoStreamCount++;
			}
			else if (codecType == AVMEDIA_TYPE_AUDIO) {
				audioLanguages.add(getStreamLanguage(context.streams(i).index()));
			}
		}
		
		if (audioLanguages.size() <= 1) {
			return;
		}
		
		String varStreamMap = buildVariantStreamMap(videoStreamCount, audioLanguages);
		if (StringUtils.isBlank(varStreamMap)) {
			return;
		}
		
		options.put("var_stream_map", varStreamMap);
		options.put("master_pl_name", initialResourceNameWithoutExtension + extension);
		
		String variantPlaylistOutputURL = getVariantPlaylistOutputURL();
		av_free(context.url());
		context.url(new BytePointer(av_malloc(variantPlaylistOutputURL.getBytes().length + 1L))
				.putString(variantPlaylistOutputURL));
		segmentFilename = getVariantSegmentFilename();
		options.put("hls_segment_filename", segmentFilename);
		variantStreamMappingEnabled = true;
		
		logger.info("HLS variant stream mapping is enabled for stream:{} output:{} var_stream_map:{}", streamId, variantPlaylistOutputURL, varStreamMap);
	}
	
	public String buildVariantStreamMap(int videoStreamCount, int audioStreamCount) {
		List<Optional<String>> audioLanguages = new ArrayList<>();
		for (int i = 0; i < audioStreamCount; i++) {
			audioLanguages.add(Optional.empty());
		}
		return buildVariantStreamMap(videoStreamCount, audioLanguages);
	}
	
	public String buildVariantStreamMap(int videoStreamCount, List<Optional<String>> audioLanguages) {
		StringBuilder varStreamMapBuilder = new StringBuilder();
		if (videoStreamCount > 0) {
			varStreamMapBuilder.append("v:0,agroup:").append(VARIANT_AUDIO_GROUP).append(" ");
		}
		
		for (int i = 0; i < audioLanguages.size(); i++) {
			varStreamMapBuilder.append("a:").append(i)
					.append(",agroup:").append(VARIANT_AUDIO_GROUP)
					.append(",name:").append(audioLanguages.get(i).orElse("audio_" + i))
					.append(",language:").append(audioLanguages.get(i).orElse("und"));
			if (i == 0) {
				varStreamMapBuilder.append(",default:yes");
			}
			if (i < audioLanguages.size() - 1) {
				varStreamMapBuilder.append(" ");
			}
		}
		
		return varStreamMapBuilder.toString();
	}
	
	public String getVariantPlaylistOutputURL() {
		return insertVariantSpecifierBeforeExtension(getOutputURL());
	}
	
	public String getVariantSegmentFilename() {
		if (segmentFilename.contains("%v")) {
			return segmentFilename;
		}
		int suffixIndex = segmentFilename.indexOf(segmentFileNameSuffix);
		if (suffixIndex >= 0) {
			return segmentFilename.substring(0, suffixIndex) + "_%v" + segmentFilename.substring(suffixIndex);
		}
		return insertVariantSpecifierBeforeExtension(segmentFilename);
	}
	
	public String insertVariantSpecifierBeforeExtension(String fileName) {
		if (fileName.contains("%v")) {
			return fileName;
		}
		int extensionIndex = fileName.lastIndexOf(extension);
		if (extensionIndex >= 0) {
			return fileName.substring(0, extensionIndex) + "_%v" + fileName.substring(extensionIndex);
		}
		int dotIndex = fileName.lastIndexOf(LETTER_DOT);
		if (dotIndex >= 0) {
			return fileName.substring(0, dotIndex) + "_%v" + fileName.substring(dotIndex);
		}
		return fileName + "_%v";
	}

	public void createID3StreamIfRequired() {
		if(id3Enabled) {
			logger.info("ID3 tag is enabled for stream:{}", streamId);
			id3DataPkt = avcodec.av_packet_alloc();
			av_init_packet(id3DataPkt);

			addID3Stream();
		}
	}

	/**
	 * {@inheritDoc}
	 */
	@Override
	public synchronized void writeTrailer() {
		if(!isRunning.get())
			return;

		super.writeTrailer();
		webVttPlaylistManager.synchronizeFinalPlaylists();

		//We provide a solution to have full mp4 recording even for stream are interrupted.
		//It works in this way:
		// - The `append_list` hls flag is set
		// - The `hls_playlist_type` is set to `event`
		// - Use the S3 uploading with hls-upload http endpoint 
		// - The `hlsToMp4ConversionEnabled` is set to true
		// - `deleteFileOnExit` is set to false

		// then it will create a mp4 file from the hls segments and m3u8 file with have full recording



		if (StringUtils.isBlank(this.httpEndpoint)) 
		{
			logger.info("Delete File onexit:{} upload to S3:{} stream:{} hls time:{} hlslist size:{}",
					deleteFileOnExit, uploadHLSToS3, streamId, hlsTime, hlsListSize);
			FileTime cleanupCutoff = FileTime.from(Instant.now());

			vertx.setTimer(Integer.parseInt(hlsTime) * Integer.parseInt(hlsListSize) * 1000l, l -> 
			{
				//final String filenameWithoutExtension = file.getName().substring(0, file.getName().lastIndexOf(extension));

				//SEGMENT_SUFFIX_TS is %09d.ts
				//convert segmentFileName to regular expression

				int indexOfSuffix = StringUtils.isNotEmpty(segmentFileNameSuffix)
						? segmentFilename.lastIndexOf(segmentFileNameSuffix)
						: segmentFilename.lastIndexOf(LETTER_DOT);
				if (indexOfSuffix < 0) {
					indexOfSuffix = segmentFilename.lastIndexOf(LETTER_DOT);
				}

				String regularExpression = getHLSFilesRegularExpression(indexOfSuffix);
				File[] files = getHLSFilesInDirectory(file, regularExpression);

				if (files != null)
				{
					for (int i = 0; i < files.length; i++) 
					{

						handleFinalization(files[i], cleanupCutoff);
					}
				}

				if (segmentInitFilename != null) {
					handleFinalization(new File(file.getParentFile() + File.separator + segmentInitFilename), cleanupCutoff);
				}
			});
		}
		else {

			try {
				String filePath = getAppSettings().getS3StreamsFolderPath() + File.separator 
						+ (this.subFolder != null ? this.subFolder : "") + streamId;

				notifyStreamFinish(streamId,filePath);
			} catch (IOException e) {
				throw new RuntimeException("failed to notify finished http endpoint");
			}
		}

	}
	
	public String getHLSFilesRegularExpression(int indexOfSuffix) {
		return buildHLSFilesRegularExpression(segmentFilename, indexOfSuffix, variantStreamMappingEnabled);
	}

	@VisibleForTesting
	static String buildHLSFilesRegularExpression(String segmentFilename, int indexOfSuffix, boolean variantStreamMappingEnabled) {
		String filePrefix = segmentFilename.substring(segmentFilename.lastIndexOf("/") + 1, indexOfSuffix);
		String suffixWithExtension = segmentFilename.substring(indexOfSuffix);
		int dotIndex = suffixWithExtension.lastIndexOf(LETTER_DOT);
		String suffixRegex = segmentSuffixToRegex(dotIndex >= 0 ? suffixWithExtension.substring(0, dotIndex) : suffixWithExtension);
		if (variantStreamMappingEnabled) {
			String baseName = filePrefix.endsWith("_%v") ? filePrefix.substring(0, filePrefix.length() - 3) : filePrefix;
			String variantPrefix = Pattern.quote(baseName + "_") + "[^.]+";
			return "^(?:" + variantPrefix + "(?:\\.m3u8|" + suffixRegex + "\\.(?:" + TS_EXTENSION + "|" + FMP4_EXTENSION + "|vtt))"
					+ "|" + Pattern.quote(baseName) + "_subtitles_\\d+_\\d+\\.vtt)$";
		}
		return "^" + Pattern.quote(filePrefix) + "(?:" + suffixRegex + "\\.(?:" + TS_EXTENSION + "|" + FMP4_EXTENSION + ")"
				+ "|_master\\.m3u8|_subtitles_\\d+\\.m3u8|_subtitles_\\d+_\\d+\\.vtt)$";
	}

	private static String segmentSuffixToRegex(String suffixFormat) {
		boolean strftime = suffixFormat.contains("%s") || suffixFormat.contains("%Y") || suffixFormat.contains("%m");
		StringBuilder regex = new StringBuilder();
		int i = 0;
		while (i < suffixFormat.length()) {
			if (suffixFormat.charAt(i) != '%' || i + 1 >= suffixFormat.length()) {
				int start = i++;
				while (i < suffixFormat.length() && suffixFormat.charAt(i) != '%') {
					i++;
				}
				regex.append(Pattern.quote(suffixFormat.substring(start, i)));
				continue;
			}

			int pos = i + 1;
			boolean escapedPercent = suffixFormat.charAt(pos) == '%';
			if (escapedPercent) {
				pos++;
			}

			int digitsStart = pos;
			while (pos < suffixFormat.length() && Character.isDigit(suffixFormat.charAt(pos))) {
				pos++;
			}
			boolean isPrintfInt = pos < suffixFormat.length()
					&& (suffixFormat.charAt(pos) == 'd' || suffixFormat.charAt(pos) == 'i' || suffixFormat.charAt(pos) == 'u');

			if (isPrintfInt && (escapedPercent ? strftime : !(strftime && digitsStart == pos && suffixFormat.charAt(pos) == 'd'))) {
				int width = (pos > digitsStart && pos - digitsStart <= 9) ? Integer.parseInt(suffixFormat.substring(digitsStart, pos)) : 0;
				regex.append(width > 0 ? "\\d{" + width + "}" : "\\d+");
				i = pos + 1;
				continue;
			}
			if (escapedPercent) {
				regex.append(Pattern.quote("%"));
				i += 2;
				continue;
			}

			regex.append(switch (suffixFormat.charAt(i + 1)) {
				case 'Y' -> "\\d{4}";
				case 'y', 'm', 'd', 'H', 'M', 'S', 'I', 'U', 'W' -> "\\d{2}";
				case 'j' -> "\\d{3}";
				case 's' -> "\\d{10}";
				case 'F' -> "\\d{4}-\\d{2}-\\d{2}";
				case 'T' -> "\\d{2}:\\d{2}:\\d{2}";
				default -> "[^./]+";
			});
			i += 2;
		}
		return regex.toString();
	}

	@SuppressWarnings("javasecurity:S2076") //because we check if input url is valid or not
	public static boolean convertToMp4(String inputUrl, String outputUrl) {
		boolean result = false;

		URL url = null;
		try {
			url = new URL(inputUrl);
		} catch (MalformedURLException e) {
			File file = new File(inputUrl);
			if (file.exists()) {
				try {
					url = file.toURI().toURL();
				} catch (MalformedURLException ex) {
					logger.error("Failed to convert file path to URL: {}", inputUrl);
					return false;
				}
			} else {
				logger.error("Input is neither a valid URL nor an existing file path: {}", inputUrl);
				return false;
			}
		}

		try {


			long startTime = System.currentTimeMillis();
			String ffmpeg = Loader.load(org.bytedeco.ffmpeg.ffmpeg.class);

			String[] parameters = new String[] {ffmpeg, "-i",  url.toString(), "-codec", "copy",  "-bsf:a", "aac_adtstoasc", outputUrl, "-y"};

			logger.info("Converting HLS to MP4 with command: {}", String.join(" ", parameters));

			ProcessBuilder pb = new ProcessBuilder(parameters);
			pb.redirectErrorStream(true); // Combine error and output streams

			Process process = pb.start();
			InputStream inputStream = process.getInputStream();
			byte[] data = new byte[1024];
			int length = 0;
			while ((length = inputStream.read(data, 0, data.length)) > 0) {
				logger.info(new String(data, 0, length));
			}

			result = process.waitFor() == 0;

			long duration = System.currentTimeMillis() - startTime;
			logger.info("HLS to MP4 conversion finished for input: {} output: {} and success:{} elapsed:{}ms", inputUrl, outputUrl, result, duration);
		} 
		catch (IOException e) 
		{
			logger.error("Error while converting HLS to MP4: {}", ExceptionUtils.getStackTrace(e));
		} 
		catch (InterruptedException e) {
			logger.error("Error while converting HLS to MP4: {}", ExceptionUtils.getStackTrace(e));
			Thread.currentThread().interrupt();
		}

		return result;
	}

	public void notifyStreamFinish(String streamId,String filePath) throws IOException {

		CloseableHttpClient client = getAppAdaptor().getHttpClient();
		if(client == null)
			return;

		HttpPost streamFinishNotify = new HttpPost(replaceDoubleSlashesWithSingleSlash(httpEndpoint));

		JsonObject streamFinished = new JsonObject();

		streamFinished.addProperty("streamId", streamId);
		streamFinished.addProperty("filePath", filePath);
		streamFinished.addProperty("command", WebSocketConstants.PUBLISH_FINISHED);

		streamFinishNotify.setEntity(new StringEntity(streamFinished.toString()));

		client.execute(streamFinishNotify);
	}

	@VisibleForTesting
	void handleFinalization(File file, FileTime cleanupCutoff) {

		try {
			if (Files.getLastModifiedTime(file.toPath()).compareTo(cleanupCutoff) >= 0) {
				logger.debug("Skipping HLS finalization for file modified since cleanup was scheduled: {}", file.getAbsolutePath());
				return;
			}

			if (uploadHLSToS3 && storageClient.isEnabled()) 
			{
				String path = replaceDoubleSlashesWithSingleSlash(s3StreamsFolderPath + File.separator
						+ (subFolder != null ? subFolder : "") + File.separator + file.getName());
				storageClient.save(path, file, deleteFileOnExit);


			} else if (deleteFileOnExit) {
				Files.deleteIfExists(file.toPath());
			}
		} catch (IOException e) {
			logger.error(e.getMessage());
		}
	}

	public static File[] getHLSFilesInDirectory(File localFile, String regularExpression) {
		File parent = localFile.getParentFile();
		if (parent == null) {
			return null;
		}
		return parent.listFiles((dir, name) ->
		//matches m3u8 file or ts segment file
		name.equals(localFile.getName()) || name.matches(regularExpression)
				);
	}


	@Override
	public synchronized boolean addStream(AVCodec codec, AVCodecContext codecContext, int streamIndex) {
		AVCodecParameters codecParameter = new AVCodecParameters();
		int ret = avcodec_parameters_from_context(codecParameter, codecContext);
		if (ret < 0) {
			logger.error("Cannot get codec parameters for {}", streamId);
		}

		//call super directly because no need to add bit stream filter
		return super.addStream(codecParameter, codecContext.time_base(), streamIndex, Optional.empty());
	}



	public synchronized void setSeiData(String data) {


		int nbStreams = getOutputFormatContext().nb_streams();

		boolean hevcCodec = false;
		boolean h264Codec = false;
		for (int i = 0; i < nbStreams; i++) {
			AVStream stream = getOutputFormatContext().streams(i);
			if (stream.codecpar().codec_type() == AVMEDIA_TYPE_VIDEO) {
				if (stream.codecpar().codec_id() == AV_CODEC_ID_H264) {
					h264Codec = true;
				}
				else if (stream.codecpar().codec_id() == AV_CODEC_ID_H265) {
					hevcCodec = true;
				}
			}
		}

		if (!h264Codec && !hevcCodec) {
			logger.warn("There is no video stream in the muxer, so cannot add SEI data to the muxer. Stream id: {}", streamId);
			return;
		}

		//according to the documentation SEI data is  UUID(128bit(16 byte)) + data

		// nal unit becomes 00 00 01 + NAL type + SEI type + payload size + payload + align bits
		int length = data.getBytes().length;
		int payloadSize = 16 + length;

		int lengthByteCount = payloadSize / 0xff;

		int remaining = payloadSize % 0xff;
		if (remaining != 0) {
			lengthByteCount++;
		}

		int totalLength = 4 + 1 + 1 + lengthByteCount + payloadSize + 1;


		if (hevcCodec) {
			totalLength += 1; //because of nal unit header is 2 bytes
		}
		pendingSEIData = ByteBuffer.allocateDirect(totalLength);


		if (StringUtils.equals(getBitStreamFilter(), BITSTREAM_FILTER_H264_MP4TOANNEXB) || StringUtils.equals(getBitStreamFilter(), BITSTREAM_FILTER_HEVC_MP4TOANNEXB)
				|| HLS_SEGMENT_TYPE_FMP4.equals(hlsSegmentType)) 
		{
			pendingSEIData.putInt(totalLength-4); 

		}
		else {
			pendingSEIData.put((byte)0x00); //start code
			pendingSEIData.put((byte)0x00); //start code
			pendingSEIData.put((byte)0x00); //start code
			pendingSEIData.put((byte)0x01); //start code
		}
		if (h264Codec) {
			pendingSEIData.put((byte) 0x06); // NAL type
		} 
		else 
		{ //HEVC
			pendingSEIData.put((byte) 0x4E); // NAL type
			pendingSEIData.put((byte) 0x01); // NAL type
		}
		pendingSEIData.put((byte)0x05); //SEI type


		for (int i = 0; i < lengthByteCount-1; i++) {
			pendingSEIData.put((byte) 0xff);
		}

		pendingSEIData.put((byte)remaining);  //if payload size is bigger than 0xff, it should be 2 bytes

		UUID uuid = UUID.randomUUID();

		pendingSEIData.putLong(uuid.getMostSignificantBits());
		pendingSEIData.putLong(uuid.getLeastSignificantBits());
		pendingSEIData.put(data.getBytes());		
		pendingSEIData.put((byte)0x80); //RBSP to align the bits
		pendingSEIData.rewind();


	}

	public static void logError(int ret, String message, String streamId) {
		if (ret < 0 && logger.isErrorEnabled()) {
			logger.error(message, streamId, Muxer.getErrorDefinition(ret));
		}
	}


	@Override
	public synchronized boolean addStream(AVCodecParameters codecParameters, AVRational timebase, int streamIndex) 
	{
		return addStream(codecParameters, timebase, streamIndex, Optional.empty());
	}

	@Override
	public synchronized boolean addStream(AVCodecParameters codecParameters, AVRational timebase, int streamIndex, Optional<String> language) 
	{

		if (codecParameters.codec_id() == AV_CODEC_ID_H264) {
			setBitstreamFilter(BITSTREAM_FILTER_H264_MP4TOANNEXB);
		}
		else if (codecParameters.codec_id() == AV_CODEC_ID_H265){
			setBitstreamFilter(BITSTREAM_FILTER_HEVC_MP4TOANNEXB);
		}
		else if (codecParameters.codec_id() == AV_CODEC_ID_AAC && HLS_SEGMENT_TYPE_FMP4.equals(hlsSegmentType)) {
			//we need this conversion for fmp4
			setAudioBitreamFilter("aac_adtstoasc");
		}

		return super.addStream(codecParameters, timebase, streamIndex, language);
	}

	public boolean addID3Stream() {
		AVCodecParameters codecParameter = new AVCodecParameters();

		codecParameter.codec_type(AVMEDIA_TYPE_DATA);
		codecParameter.codec_id(AV_CODEC_ID_TIMED_ID3);
		id3StreamIndex = getNextAvailableStreamIndex();

		return super.addStream(codecParameter, MuxAdaptor.getTimeBaseForMs(), id3StreamIndex);
	}
	
	public int getNextAvailableStreamIndex() {
		int nextAvailableStreamIndex = 0;
		for (Integer streamIndex : registeredStreamIndexList) {
			if (streamIndex != null && streamIndex >= nextAvailableStreamIndex) {
				nextAvailableStreamIndex = streamIndex + 1;
			}
		}
		return nextAvailableStreamIndex;
	}

	/**
	 * Gets stable bandwidth in bits per second for generation of _adaptive master file, since that's what spec requires.
	 * Tries to get it from ABR settings, if ABR is not set then calculates it from the average.
	 */
	public long getStableBandwidthBps() {
		long bitrate = 0;
		List<EncoderSettings> encoderSettings = getAppSettings().getEncoderSettings();
		if (encoderSettings != null) {
			for (EncoderSettings settings : encoderSettings) {
				if (settings.getHeight() == getResolution()) {
					bitrate = (long) settings.getVideoBitrate() + settings.getAudioBitrate();
					break;
				}
			}
		}

		if (bitrate == 0) {
			bitrate = getAverageBitrate();
		}

		//round up to a coarse step so small changes don't move it, and never go back down
		long capped = bitrate + (bitrate * BANDWIDTH_HEADROOM_PERCENT / 100);
		capped = (capped / BANDWIDTH_STEP + 1) * BANDWIDTH_STEP;
		if (capped > stableBandwidthBps) {
			stableBandwidthBps = capped;
		}
		return stableBandwidthBps;
	}

	public String getHlsListSize() {
		return hlsListSize;
	}

	public void setHlsListSize(String hlsListSize) {
		this.hlsListSize = hlsListSize;
	}

	public String getHlsTime() {
		return hlsTime;
	}

	public void setHlsTime(String hlsTime) {
		this.hlsTime = hlsTime;
	}

	public String getHlsPlayListType() {
		return hlsPlayListType;
	}

	public void setHlsPlayListType(String hlsPlayListType) {
		this.hlsPlayListType = hlsPlayListType;
	}

	public boolean isDeleteFileOnExit() {
		return deleteFileOnExit;
	}

	public void setDeleteFileOnExit(boolean deleteFileOnExist) {
		this.deleteFileOnExit = deleteFileOnExist;
	}

	public boolean isUploadingToS3(){
		return uploadHLSToS3;
	}

	public String getSegmentFilename() {
		return segmentFilename;

	}

	public void setId3Enabled(boolean id3Enabled) {
		this.id3Enabled = id3Enabled;
	}

	@Override
	protected synchronized void clearResource() {
		super.clearResource();
		if (id3DataPkt != null) {
			av_packet_free(id3DataPkt);
			id3DataPkt = null;
		}

		if (tmpPacketForSEI != null) {
			av_packet_free(tmpPacketForSEI);
			tmpPacketForSEI = null;
		}
		
	}

	public ByteBuffer getPendingSEIData() {
		return pendingSEIData;
	}

	public int getStartIndex() {
		return startIndex;
	}

	public void setStartIndex(int startIndex) {
		this.startIndex = startIndex;
	}

}
