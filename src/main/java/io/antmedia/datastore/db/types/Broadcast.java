package io.antmedia.datastore.db.types;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonProperty.Access;

import dev.morphia.annotations.Entity;
import dev.morphia.annotations.Field;
import dev.morphia.annotations.Id;
import dev.morphia.annotations.Index;
import dev.morphia.annotations.IndexOptions;
import dev.morphia.annotations.Indexes;
import dev.morphia.utils.IndexType;
import io.antmedia.AntMediaApplicationAdapter;
import io.antmedia.EncoderSettings;
import io.antmedia.muxer.IAntMediaStreamHandler;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.Setter;


@Schema(description="The basic broadcast class")
@Entity(value = "broadcast")
@Indexes({ @Index(fields = @Field(value = "name", type = IndexType.TEXT)), 
	@Index(fields = @Field("streamId"), options = @IndexOptions(unique = true, name="streamId_unique_index")), 
	@Index(fields = @Field("status")),
	@Index(fields = @Field("originAdress")),
	@Index(fields = @Field("fetcherNode")) })
public class Broadcast {

	public static final String FETCHER_DESIRED_ACTION_START = "start";
	public static final String FETCHER_DESIRED_ACTION_STOP = "stop";

	@JsonIgnore
	@Id
	private ObjectId dbId;

	/**
	 * id of the broadcast
	 */
	@Schema(description = "the id of the stream")
	private String streamId;

	/**
	 * "finished", "broadcasting", "created"
	 */

	@Schema(description = "the status of the stream", allowableValues = {"finished","broadcasting","created","preparing","error","failed"})
	private String status;

	@Schema(description = "The status of the playlist. It's usable if type is playlist", allowableValues = {"finished","broadcasting","created","preparing","error","failed"})
	private String playListStatus;
	
	/**
	 * "liveStream", "ipCamera", "streamSource", "VoD", "playlist", "NDI"
	 */
	@Schema(description = "the type of the stream", allowableValues = {"liveStream","ipCamera","streamSource","VoD","playlist","NDI"})
	private String type;

	/**
	 * "WebRTC", "RTMP", "Pull", "SRT", "NDI"
	 */
	@Schema(description = "The publish type of the stream. It's read-only and its value updated on the server side", allowableValues = {"WebRTC","RTMP","Pull","SRT","NDI"})
	private String publishType;

	/**
	 * name of the broadcast
	 */
	@Schema(description = "the name of the stream")
	private String name;

	/**
	 * description of the broadcast
	 */
	@Schema(description ="the description of the stream")
	private String description;

	/**
	 * It is a video filter for the service, this value is controlled by the
	 * user, default value is true in the db
	 */
	@Schema(description ="it is a video filter for the service, this value is controlled by the user, default value is true in the db")
	private boolean publish = true;

	/**
	 * date when record is created in milliseconds
	 */
	@Schema(description ="the date when record is created in milliseconds")
	private long date;

	/**
	 * Planned start date unix timestamp in seconds
	 * This parameter is not mandatory, default parameter is null
	 *
	 * This feature is enabled in RTMP and WebRTC streams
	 * Streams are accepting when plannedStartDate is lower than now(Unix Timestamp)
	 */
	@Schema(description ="the planned start date")
	private long plannedStartDate;

	/**
	 * Planned end date unix timestamp in seconds
	 * This parameter is not mandatory, default parameter is null
	 *
	 * This feature is enabled in RTMP and WebRTC streams
	 * Streams are accepting when plannedEndDate is higher than now(Unix Timestamp)
	 */
	@Schema(description ="the planned end date")
	private long plannedEndDate;

	/**
	 * duration of the stream in milliseconds
	 */
	@Schema(description ="the duration of the stream in milliseconds")
	private long duration;

	@Schema(description ="the list of endpoints such as Facebook, Twitter or custom RTMP endpoints  ")
	private List<Endpoint> endPointList;


	@Schema(description ="the list broadcasts in the playlis. This list has values when the broadcast type is playlist")
	private List<PlayListItem> playListItemList;

	/**
	 * is public
	 */
	@Schema(description ="the identifier of whether stream is public or not")
	private boolean publicStream = true;

	/**
	 * If this stream is a 360 degree video
	 */
	@Schema(description ="the identifier of whether stream is 360 or not")
	private boolean is360 = false;

	/**
	 * This is the url that will be notified when stream is published, ended and
	 * muxing finished
	 *
	 * It sends some variables with POST UrlEncodedForm
	 *
	 * variables are "id" mandatory This is the id of the broadcast
	 *
	 * "action" mandatory This parameter defines what happened. Values can be
	 * "liveStreamStarted" this parameter is sent when stream is started
	 *
	 * "liveStreamEnded" this parameter is sent when stream is finished
	 *
	 * "vodReady" this parameter is sent when vod(mp4) file ready. It is
	 * typically a few seconds later after "liveStreamEnded"
	 *
	 *
	 * "vodName" It is sent with "vodReady" action. This is the name of the file
	 * physicall recorded file
	 *
	 * "streamName" optional It is sent with above parameters if stream name
	 * exists
	 *
	 * "category" optional It is sent if category exists
	 *
	 */

	@Schema(description ="the url that will be notified when stream is published, ended and muxing finished")
	private String listenerHookURL;

	@Schema(description ="the category of the stream")
	private String category;

	@Schema(description ="the IP Address of the IP Camera or publisher")
	private String ipAddr;

	@Schema(description ="the user name of the IP Camera")
	private String username;

	@Schema(description ="the password of the IP Camera")
	private String password;

	@Schema(description ="the quality of the incoming stream during publishing")
	private String quality;

	@Schema(description ="the speed of the incoming stream, for better quality and performance it should be around 1.00")
	private double speed;

	/**
	 * This is the stream url for fetching stream.
	 * It has a value for IPCameras and streams in the cloud
	 */
	@Schema(description ="the stream URL for fetching stream, especially should be defined for IP Cameras or Cloud streams")
	private String streamUrl;

	/**
	 * This is the origin address server broadcasting.
	 */
	@Schema(description ="the origin address server broadcasting")
	private String originAdress;

	/**
	 * What the user wants for a pulled source. Only user actions write it, a crash, a shutdown or a failed attempt
	 * never does. See {@link #getFetcherDesiredAction()} for rows saved before it existed.
	 */
	@Schema(description = "What the user wants for a stream source or IP camera, set by the server", allowableValues = {FETCHER_DESIRED_ACTION_START, FETCHER_DESIRED_ACTION_STOP})
	@JsonProperty(access = Access.READ_ONLY)
	@Setter
	private String fetcherDesiredAction;

	/**
	 * The one node allowed to fetch this source, null when no node holds it. Only that node writes itself here.
	 */
	@Schema(description = "The node that fetches this stream source or IP camera, set by the server")
	@JsonProperty(access = Access.READ_ONLY)
	@Getter
	@Setter
	private String fetcherNode;

	/**
	 * Set by the user. While this node is alive and able to fetch, every start of the source goes to it alone.
	 * Blank means none.
	 */
	@Schema(description = "Address of the cluster node that fetches this stream source or IP camera, as in the cluster node list. "
			+ "While that node is alive every start goes to it, also when it is full or fails; another node takes the source only while it is dead. "
			+ "A source that already runs elsewhere is not moved. Empty for no preference")
	@Getter
	@Setter
	private String preferredFetcherNode;

	@Schema(description = "Consecutive failed fetch attempts of this stream source or IP camera on any node, set by the server")
	@JsonProperty(access = Access.READ_ONLY)
	@Getter
	@Setter
	private int fetcherFailures;

	/**
	 * Mp4 muxing is enabled or not for the stream
	 * 1 means enabled, -1 means disabled, 0 means no settings for the stream
	 */
	@Schema(description ="MP4 muxing whether enabled or not for the stream, 1 means enabled, -1 means disabled, 0 means no settings for the stream")
	private int mp4Enabled = 0;

	/**
	 * WebM muxing is enabled or not for the stream
	 * 1 means enabled, -1 means disabled, 0 means no settings for the stream
	 */
	@Schema(description ="WebM muxing whether enabled or not for the stream, 1 means enabled, -1 means disabled, 0 means no settings for the stream")
	private int webMEnabled = 0;
	
	/**
	 * Initial time to start playing. It can be used in VoD file or stream sources that has seek support 
	 * If it's a VoD file, it can seek to that time and start playing there
	 */
	@Schema(description ="Initial time to start playing. It can be used in VoD file or stream sources that has seek support")
	private long seekTimeInMs = 0;
	
	/**
	 * The number of subtracks that is allowed to be created for the broadcast.
	 * It's useful for limiting number of conference attendees. Default value is -1
	 * and -1 means no limit
	 */
	@Schema(description ="Number of subtracks that is allowed to be created for the broadcast. It's usefult for limiting number of conference attendees. Default value is -1  and it means no limit")
	private int subtracksLimit = -1;

	/**
	 * This is the expire time in milliseconds For instance if this value is
	 * 10000 then broadcast should be started in 10 seconds after it is created.
	 *
	 * If expire duration is 0, then stream will never expire
	 */
	@Schema(description ="the expire time in milliseconds For instance if this value is 10000 then broadcast should be started in 10 seconds after it is created.If expire duration is 0, then stream will never expire")
	private int expireDurationMS;

	/**
	 * RTMP URL where to publish live stream to
	 */
	@Schema(description ="the RTMP URL where to publish live stream to")
	private String rtmpURL;

	/**
	 * zombi It is true, if a broadcast that is not added to data store through
	 * rest service or management console It is false by default
	 *
	 */
	@Schema(description ="This value is true when a broadcast is created directly through streaming without created earlier through rest service. It is false by default")
	private boolean zombi = false;

	/**
	 * Number of audio and video packets that is being pending to be encoded
	 * in the queue
	 */

	@Schema(description ="Number of packets ingested and waiting for processing. It generally makes sense in RTMP, SRT ingest and Stream Source pull. This number"
			+ "should be low less than 10 ")
	private int pendingPacketSize = 0;

	/**
	 * number of hls viewers of the stream
	 */

	@Schema(description ="the number of HLS viewers of the stream")
	private int hlsViewerCount = 0;
	

	/**
	 * number of dash viewers of the stream
	 */
	@Schema(description ="the number of DASH viewers of the stream")
	private int dashViewerCount = 0;

	@Schema(description ="the number of WebRTC viewers of the stream")
	private int webRTCViewerCount = 0;

	@Schema(description ="the number of RTMP viewers of the stream")
	private int rtmpViewerCount = 0;

	/**
	 * The last time this stream started, for every stream type: each publish start and each fetch attempt of a pulled
	 * source write it again.
	 */
	@Schema(description ="Publishing start time of the stream in unixtimestamp milliseconds")
	private long startTime = 0;

	@Schema(description ="The received total bytes until now")
	private long receivedBytes = 0;

	@Schema(description ="The received bitrate per seconds")
	private long bitrate = 0;
	
	@Schema(description ="Width of the incoming stream")
	private int width = 0;
	
	@Schema(description ="Height of the incoming stream")
	private int height = 0;
	
	@Schema(description ="Number of frames ingested and waiting for encoding. This number should be low less than 10 ")
	private int encoderQueueSize = 0;
	
	@Schema(description ="Number of drop packets in total while ingesting. The packets can be drop if the server is loaded or WebRTC connectivity is not healthy. This value should be zero in perfect scenario")
	private int dropPacketCountInIngestion;

	@Schema(description ="Number of dropped frames in total while transcoding the stream. If there is an adaptive bitrate and server is loaded, "
			+ "encoder may not transcode the stream in real-time and frames can be dropped to not cause memory crash")
	private int dropFrameCountInEncoding;
	
	@Schema(description ="Lost packets' ratio in WebRTC ingest. This value should be 0.01(%1)")
	private double packetLostRatio;
	
	@Schema(description ="Number of packets lost in WebRTC ingest")
	private int packetsLost;
	
	@Schema(description ="Jitter milliseconds in WebRTC ingest. This value should be less than 50ms. The lesser the better")
	private int jitterMs;
	
	@Schema(description ="Round Trip Time milliseconds in WebRTC ingest. This value should be less than 50ms. The lesser the better")
	private int rttMs;
	
	@Schema(description ="User - Agent")
	private String userAgent = "N/A";
	
	@Schema(description ="Remote IP of the stream")
	private String remoteIp;

	@Schema(description ="latitude of the broadcasting location")
	private String latitude;

	@Schema(description ="longitude of the broadcasting location")
	private String longitude;

	@Schema(description ="altitude of the broadcasting location")
	private String altitude;

	@Schema(description ="If this broadcast is a track of a WebRTC stream. This variable is Id of that stream.")
	private String mainTrackStreamId;

	@Schema(description ="Absolute start time in milliseconds - unix timestamp. It's used for measuring the absolute latency")
	private long absoluteStartTimeMs;

	@Schema(description ="Number of the allowed maximum WebRTC viewers for the broadcast")
	private int webRTCViewerLimit = -1;

	@Schema(description ="Number of the allowed maximum HLS viewers for the broadcast")
	private int hlsViewerLimit = -1;
	
	@Schema(description ="Number of the allowed maximum DASH viewers for the broadcast")
	private int dashViewerLimit = -1;

	@Schema(description ="Name of the subfolder that will contain stream files")
	private String subFolder;

	@Schema(description ="Passphrase this stream must be published with over SRT. It overrides the application level srtPassphrase. Blank falls back to the application setting.")
	@Getter
	@Setter
	private String srtPassphraseOverride;

	/**
	 * Current playing index for play lists
	 */
	@Schema(description ="Current playing index for playlist types")
	private int currentPlayIndex = 0;
	
	/**
	 * Metadata field for custom usage
	 */
	@Schema(description ="Metadata for custom usage. NDI broadcasts store NDI in this field.")
	private String metaData = null;
	
	/**
	 * The flag to enable/disable looping playlist. 
	 * If it's true, playlist will be loop infinitely. If it's false, playlist played once and finished.
	 * It's enable by default
	 */
	@Schema(description ="the identifier of playlist loop status")
	private boolean playlistLoopEnabled = true;
	
	/**
	 * Update time of the Broadcast object
	 * This parameter updates consistently according to broadcast status
	 */
	private long updateTime = 0;

	/**
	 * Broadcast role for selective playback
	 */
	@Schema(description ="Broadcast role for selective playback")
	private String role = null;

	@Schema(description = "the HLS parameters of the broadcast")
	private HLSParameters hlsParameters = null;

	@Schema(description ="The identifier of whether stream should start/stop automatically. It's effective for Stream Sources/IP Cameras. "
			+ "If there is no viewer after certain amount of seconds, it will stop. If there is an user want to watch the stream, it will start automatically")
	private boolean autoStartStopEnabled = false;

	@Schema(description ="The list of encoder settings")
	private List<EncoderSettings> encoderSettingsList;
	
	
	/**
	 * If this broadcast is a virtual or not.
	 * For the conference calls, broadcasts are virtual. 
	 * It means that they are not real streams but they are just a reference to the main stream.
	 * On the other hand, virtual streams can be real streams as well. 
	 */
	private boolean virtual = false;
	
	/**
	 * This parameter indicates the maximum idle time in seconds without updating the broadcast
	 * If broadcast is not updated as long as this value, webhook is fired 
	 */
	private int maxIdleTime = 0;
	

	@Entity
	public static class HLSParameters
	{

		@Schema(description ="Duration of segments in m3u8 files in seconds")
		private String hlsTime;

		@Schema(description ="Set the maximum number of playlist entries, If 0 the list file will contain all the segments")
		private String hlsListSize;

	
		@Schema(description ="Playlist type of m3u8 files, Can be 'event' or 'vod' or empty")
		private String hlsPlayListType;


		public String getHlsTime() {
			return hlsTime;
		}

		public void setHlsTime(String hlsTime) {
			this.hlsTime = hlsTime;
		}

		public String getHlsListSize() {
			return hlsListSize;
		}

		public void setHlsListSize(String hlsListSize) {
			this.hlsListSize = hlsListSize;
		}

		public String getHlsPlayListType() {
			return hlsPlayListType;
		}

		public void setHlsPlayListType(String hlsPlayListType) {
			this.hlsPlayListType = hlsPlayListType;
		}
	}
	
	@Entity
	public static class PlayListItem
	{
		String streamUrl;
		String type;
		String name;
		
		/**
		 * Duration of this item in milliseconds. It's calculated by Ant Media Server
		 */
		private long durationInMs;
		
		/**
		 * Initial time to get the playlist item is started. 
		 * If it's a VoD file, it can seek to that time and start playing there
		 */
		private long seekTimeInMs = 0;

		public PlayListItem() {
			//need constructor
		}

		public PlayListItem(String streamUrl, String type) {
			this.streamUrl = streamUrl;
			this.type = type;
		}

		public String getStreamUrl() {
			return streamUrl;
		}
		public void setStreamUrl(String streamUrl) {
			this.streamUrl = streamUrl;
		}
		public String getType() {
			return type;
		}
		public void setType(String type) {
			this.type = type;
		}

		public long getSeekTimeInMs() {
			return seekTimeInMs;
		}

		public void setSeekTimeInMs(long seekTimeInMs) {
			this.seekTimeInMs = seekTimeInMs;
		}

		public long getDurationInMs() {
			return durationInMs;
		}

		public void setDurationInMs(long durationInMs) {
			this.durationInMs = durationInMs;
		}
		
		public String getName() {
			return name;
		}
		
		public void setName(String name) {
			this.name = name;
		}
		
	}


	public Broadcast() {
		this.type = "liveStream";
	}
	
	public Broadcast(String status, String name) {
		this.setStatus(status);
		this.setName(name);
		this.type = "liveStream";
	}

	public Broadcast(String name) {

		this.name = name;
		this.type = "liveStream";
	}

	public Broadcast(String name, String ipAddr, String username, String password, String streamUrl, String type) {

		this.name = name;
		this.ipAddr = ipAddr;
		this.username = username;
		this.password = password;
		this.streamUrl = streamUrl;
		this.type = type;
	}

	public String getStreamId() {

		if (streamId != null) {
			return streamId;
		}
		if (dbId == null) {
			return null;
		}
		return dbId.toString();

	}

	public void setStreamId(String id) throws Exception  {
		if (id == null) {
			throw new Exception("stream id cannot be null");
		}
		this.streamId = id;
	}

	public double getSpeed() {
		return speed;
	}

	public void setSpeed(double speed) {
		this.speed = speed;
	}

	public String getQuality() {
		return quality;
	}

	public void setQuality(String quality) {
		this.quality = quality;
	}

		
	public String getStatus() {
		
		if (virtual) 
		{
			return status;
		}
		else if (IAntMediaStreamHandler.BROADCAST_STATUS_BROADCASTING.equals(status) || IAntMediaStreamHandler.BROADCAST_STATUS_PREPARING.equals(status)) {
			
			if (System.currentTimeMillis() - updateTime < AntMediaApplicationAdapter.STREAM_TIMEOUT_MS) 
			{
				return status;
			}
			else {
				//if stream is stuck with broadcasting state, return its state as finished 
				return IAntMediaStreamHandler.BROADCAST_STATUS_TERMINATED_UNEXPECTEDLY;
			}
			
			
		}
		return status;
	}

	/**
	 * Pay attention to the status field. Even if you set to BROADCASTING, it will check last update time to understand if it's really broadcasting
	 * Check the {@link Broadcast#getStatus()}
	 * @param status
	 */
	public void setStatus(String status) {
		this.status = status;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public boolean isPublish() {
		return publish;
	}

	public void setPublish(boolean publish) {
		this.publish = publish;
	}

	public long getDate() {
		return date;
	}

	public void setDate(long date) {
		this.date = date;
	}

	public long getPlannedStartDate() {
		return plannedStartDate;
	}

	public void setPlannedStartDate(long plannedStartDate) {
		this.plannedStartDate = plannedStartDate;
	}

	public long getPlannedEndDate() {
		return plannedEndDate;
	}

	public void setPlannedEndDate(long plannedEndDate) {
		this.plannedEndDate = plannedEndDate;
	}

	public long getDuration() {
		return duration;
	}

	public void setDuration(Long duration) {
		this.duration = duration;
	}

	public List<Endpoint> getEndPointList() {
		return endPointList;
	}

	public void setEndPointList(List<Endpoint> endPointList) {
		this.endPointList = endPointList;
	}

	public boolean removeEndpoint(Endpoint endpoint, boolean checkRTMPUrl) {
		return endPointList != null && endPointList.removeIf(item -> checkRTMPUrl
				? Objects.equals(item.getEndpointUrl(), endpoint.getEndpointUrl())
				: Objects.equals(item.getEndpointServiceId(), endpoint.getEndpointServiceId()));
	}

	public boolean isIs360() {
		return is360;
	}

	public void setIs360(boolean is360) {
		this.is360 = is360;
	}

	public boolean isPublicStream() {
		return publicStream;
	}

	public void setPublicStream(boolean publicStream) {
		this.publicStream = publicStream;
	}

	public String getListenerHookURL() {
		return listenerHookURL;
	}

	public void setListenerHookURL(String listenerHookURL) {
		this.listenerHookURL = listenerHookURL;
	}

	public String getCategory() {
		return category;
	}

	public void setCategory(String category) {
		this.category = category;
	}

	public String getType() {
		return type;
	}

	public void setType(String type) {
		this.type = type;
	}

	public String getIpAddr() {
		return ipAddr;
	}

	public void setIpAddr(String ipAddr) {
		this.ipAddr = ipAddr;
	}

	public String getUsername() {
		return username;
	}

	public void setUsername(String username) {
		this.username = username;
	}

	public String getPassword() {
		return password;
	}

	public void setPassword(String password) {
		this.password = password;
	}


	public int getExpireDurationMS() {
		return expireDurationMS;
	}

	public void setExpireDurationMS(int expireDurationMS) {
		this.expireDurationMS = expireDurationMS;
	}

	public String getRtmpURL() {
		return rtmpURL;
	}

	public void setRtmpURL(String rtmpURL) {
		this.rtmpURL = rtmpURL;
	}

	public ObjectId getDbId() {
		return dbId;
	}

	public void setDbId(ObjectId dbId) {
		this.dbId = dbId;
	}

	public boolean isZombi() {
		return zombi;
	}

	public void setZombi(boolean zombi) {
		this.zombi = zombi;
	}

	public void resetStreamId() {
		this.streamId = null;
	}

	public String getStreamUrl() {
		return streamUrl;
	}

	public void setStreamUrl(String streamUrl) {
		this.streamUrl = streamUrl;
	}
	public int getHlsViewerCount() {
		return hlsViewerCount;
	}

	public void setHlsViewerCount(int hlsViewerCount) {
		this.hlsViewerCount = hlsViewerCount;
	}

	public int getWebRTCViewerCount() {
		return webRTCViewerCount;
	}

	public void setWebRTCViewerCount(int webRTCViewerCount) {
		this.webRTCViewerCount = webRTCViewerCount;
	}

	public int getRtmpViewerCount() {
		return rtmpViewerCount;
	}

	public void setRtmpViewerCount(int rtmpViewerCount) {
		this.rtmpViewerCount = rtmpViewerCount;
	}

	public int getPendingPacketSize() {
		return pendingPacketSize;
	}

	public void setPendingPacketSize(int pendingPacketSize) {
		this.pendingPacketSize = pendingPacketSize;
	}


	public String getOriginAdress() {
		return originAdress;
	}

	public void setOriginAdress(String originAdress) {
		this.originAdress = originAdress;
	}

	/**
	 * Rows saved before this field existed keep what boot resume always did: stream sources and IP cameras that
	 * are not on demand start, everything else does not.
	 */
	public String getFetcherDesiredAction() {
		if (fetcherDesiredAction != null) {
			return fetcherDesiredAction;
		}
		boolean pulled = AntMediaApplicationAdapter.IP_CAMERA.equals(type) || AntMediaApplicationAdapter.STREAM_SOURCE.equals(type);
		return pulled && !autoStartStopEnabled ? FETCHER_DESIRED_ACTION_START : FETCHER_DESIRED_ACTION_STOP;
	}

	public int getMp4Enabled() {
		return mp4Enabled;
	}

	public void setMp4Enabled(int mp4Enabled) {
		this.mp4Enabled = mp4Enabled;
	}

	public long getStartTime() {
		return startTime;
	}

	public void setStartTime(long startTime) {
		this.startTime = startTime;
	}

	public long getReceivedBytes() {
		return receivedBytes;
	}

	public void setReceivedBytes(long receivedBytes) {
		this.receivedBytes = receivedBytes;
	}

	public long getBitrate() {
		return bitrate;
	}

	public void setBitrate(long bitrate) {
		this.bitrate = bitrate;
	}

	public String getUserAgent() {
		return userAgent;
	}

	public void setUserAgent(String userAgent) {
		this.userAgent = userAgent;
	}

	public String getLatitude() {
		return latitude;
	}

	public void setLatitude(String latitude) {
		this.latitude = latitude;
	}

	public String getLongitude() {
		return longitude;
	}

	public void setLongitude(String longitude) {
		this.longitude = longitude;
	}

	public String getAltitude() {
		return altitude;
	}

	public void setAltitude(String altitude) {
		this.altitude = altitude;
	}

	public String getMainTrackStreamId() {
		return mainTrackStreamId;
	}

	public void setMainTrackStreamId(String mainTrackStreamId) {
		this.mainTrackStreamId = mainTrackStreamId;
	}

	public void setAbsoluteStartTimeMs(long absoluteStartTimeMs) {
		this.absoluteStartTimeMs = absoluteStartTimeMs;
	}

	public long getAbsoluteStartTimeMs() {
		return absoluteStartTimeMs;
	}

	public int getWebMEnabled() {
		return webMEnabled;
	}

	public void setWebMEnabled(int webMEnabled) {
		this.webMEnabled = webMEnabled;
	}

	public int getWebRTCViewerLimit() {
		return webRTCViewerLimit;
	}

	public void setWebRTCViewerLimit(int webRTCViewerLimit) {
		this.webRTCViewerLimit = webRTCViewerLimit;
	}

	public int getHlsViewerLimit() {
		return hlsViewerLimit;
	}

	public void setHlsViewerLimit(int hlsViewerLimit) {
		this.hlsViewerLimit = hlsViewerLimit;
	}

	public List<PlayListItem> getPlayListItemList() {
		return playListItemList;
	}

	public void setPlayListItemList(List<PlayListItem> playListItemList) {
		this.playListItemList = playListItemList;
	}

	public int getCurrentPlayIndex() {
		return currentPlayIndex ;
	}

	public void setCurrentPlayIndex(int currentPlayIndex) {
		this.currentPlayIndex = currentPlayIndex;
	}

	public void setPlayListStatus(String playListStatus) {
		this.playListStatus = playListStatus;
	}

	public String getPlayListStatus() {
		return playListStatus;
	}

	public void setSubFolder(String subFolder) { this.subFolder=subFolder; }

	public String getSubFolder() { return subFolder; }
	
	public String getPublishType() {
		return publishType;
	}

	public void setPublishType(String publishType) {
		this.publishType = publishType;
	}

	public String getMetaData() {
		return metaData;
	}

	public void setMetaData(String metaData) {
		this.metaData = metaData;
	}
	

	
	public int getDashViewerLimit() {
		return dashViewerLimit;
	}

	public void setDashViewerLimit(int dashViewerLimit) {
		this.dashViewerLimit = dashViewerLimit;
	}
	
	public int getDashViewerCount() {
		return dashViewerCount;
	}

	public void setDashViewerCount(int dashViewerCount) {
		this.dashViewerCount = dashViewerCount;
	}

	public long getUpdateTime() {
		return updateTime;
	}

	public void setUpdateTime(long updateTime) {
		this.updateTime = updateTime;
	}

	public HLSParameters getHlsParameters() {
		return hlsParameters;
	}
	public void setHlsParameters(HLSParameters hlsParameters) {
		this.hlsParameters = hlsParameters;
	}
	
	public boolean isAnyoneWatching(){
		return getDashViewerCount() != 0 || getWebRTCViewerCount() != 0 || getRtmpViewerCount() != 0 || getHlsViewerCount() != 0;
	}

	public boolean isAutoStartStopEnabled() {
		return autoStartStopEnabled;
	}

	public void setAutoStartStopEnabled(boolean autoStartStopEnabled) {
		this.autoStartStopEnabled = autoStartStopEnabled;
	}

	public long getSeekTimeInMs() {
		return seekTimeInMs;
	}

	public void setSeekTimeInMs(long seekTimeInMs) {
		this.seekTimeInMs = seekTimeInMs;
	}

	public int getSubtracksLimit() {
		return subtracksLimit;
	}

	public void setSubtracksLimit(int subtracksLimit) {
		this.subtracksLimit = subtracksLimit;
	}

	public List<EncoderSettings> getEncoderSettingsList() {
		return encoderSettingsList;
	}

	public void setEncoderSettingsList(List<EncoderSettings> encoderSettingsList) {
		this.encoderSettingsList = encoderSettingsList;
	}

	public String getRole() {
		return role;
	}

	public void setRole(String role) {
		this.role = role;
	}

	public boolean isPlaylistLoopEnabled() {
		return playlistLoopEnabled;
	}
	
	public void setPlaylistLoopEnabled(boolean playlistLoopEnabled) {
		this.playlistLoopEnabled = playlistLoopEnabled;
	}

	/**
	 * @return the width
	 */
	public int getWidth() {
		return width;
	}

	/**
	 * @param width the width to set
	 */
	public void setWidth(int width) {
		this.width = width;
	}

	/**
	 * @return the height
	 */
	public int getHeight() {
		return height;
	}

	/**
	 * @param height the height to set
	 */
	public void setHeight(int height) {
		this.height = height;
	}

	/**
	 * @return the encoderQueueSize
	 */
	public int getEncoderQueueSize() {
		return encoderQueueSize;
	}

	/**
	 * @param encoderQueueSize the encoderQueueSize to set
	 */
	public void setEncoderQueueSize(int encoderQueueSize) {
		this.encoderQueueSize = encoderQueueSize;
	}

	/**
	 * @return the dropPacketCountInIngestion
	 */
	public int getDropPacketCountInIngestion() {
		return dropPacketCountInIngestion;
	}

	/**
	 * @param dropPacketCountInIngestion the dropPacketCountInIngestion to set
	 */
	public void setDropPacketCountInIngestion(int dropPacketCountInIngestion) {
		this.dropPacketCountInIngestion = dropPacketCountInIngestion;
	}

	/**
	 * @return the dropFrameCountInEncoding
	 */
	public int getDropFrameCountInEncoding() {
		return dropFrameCountInEncoding;
	}

	/**
	 * @param dropFrameCountInEncoding the dropFrameCountInEncoding to set
	 */
	public void setDropFrameCountInEncoding(int dropFrameCountInEncoding) {
		this.dropFrameCountInEncoding = dropFrameCountInEncoding;
	}

	/**
	 * @return the packetLostRatio
	 */
	public double getPacketLostRatio() {
		return packetLostRatio;
	}

	/**
	 * @param packetLostRatio the packetLostRatio to set
	 */
	public void setPacketLostRatio(double packetLostRatio) {
		this.packetLostRatio = packetLostRatio;
	}

	/**
	 * @return the jitterMs
	 */
	public int getJitterMs() {
		return jitterMs;
	}

	/**
	 * @param jitterMs the jitterMs to set
	 */
	public void setJitterMs(int jitterMs) {
		this.jitterMs = jitterMs;
	}

	/**
	 * @return the rttMs
	 */
	public int getRttMs() {
		return rttMs;
	}

	/**
	 * @param rttMs the rttMs to set
	 */
	public void setRttMs(int rttMs) {
		this.rttMs = rttMs;
	}

	/**
	 * @return the packetsLost
	 */
	public int getPacketsLost() {
		return packetsLost;
	}

	/**
	 * @param packetsLost the packetsLost to set
	 */
	public void setPacketsLost(int packetsLost) {
		this.packetsLost = packetsLost;
	}

	/**
	 * @return the remoteIp
	 */
	public String getRemoteIp() {
		return remoteIp;
	}

	/**
	 * @param remoteIp the remoteIp to set
	 */
	public void setRemoteIp(String remoteIp) {
		this.remoteIp = remoteIp;
	}

	/**
	 * @return the virtual
	 */
	public boolean isVirtual() {
		return virtual;
	}

	/**
	 * @param virtual the virtual to set
	 */
	public void setVirtual(boolean virtual) {
		this.virtual = virtual;
	}

	public int getMaxIdleTime() {
		return maxIdleTime;
	}

	public void setMaxIdleTime(int maxIdleTime) {
		this.maxIdleTime = maxIdleTime;
	}
}
