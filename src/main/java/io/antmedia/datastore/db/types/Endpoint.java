package io.antmedia.datastore.db.types;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.google.gson.annotations.SerializedName;

import dev.morphia.annotations.AlsoLoad;
import dev.morphia.annotations.Entity;
import dev.morphia.annotations.Id;
import io.antmedia.muxer.IAntMediaStreamHandler;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The endpoint class, such as Facebook, Twitter or custom RTMP endpoints")
@Entity
public class Endpoint {

    /**
     * Keeps track of the RTMP endpoint status if it is writing or not
     * {@link IAntMediaStreamHandler#BROADCAST_STATUS_*}
     */
    @Schema(description = "Status of the RTMP muxer, possible values are started, finished, failed, broadcasting, {@link IAntMediaStreamHandler#BROADCAST_STATUS_*}")
    private String status;

    /**
     * Service name like facebook, periscope, youtube or generic
     * it should match the VideoServiceEndpoint names or it can be generic
     */
    @Schema(description = "The service name like facebook, periscope, youtube or generic")
    private String type;

    /**
     * RTMP Or SRT URL of the endpoint
     */
    @Schema(description = "RTMP or SRT URL of the endpoint")
    // records written before 2.17.1 have only rtmpUrl, 3.0 dropped that field and lost their URLs
    @SerializedName(value = "endpointUrl", alternate = "rtmpUrl")
    @AlsoLoad("rtmpUrl")
    @JsonAlias("rtmpUrl")
    private String endpointUrl;

    /**
     * Endpoint service id, this field holds the id of the endpoint
     */
    @Schema(description = "The endpoint service id, this field holds the id of the endpoint")
    @Id
    private String endpointServiceId;

    /**
     * Default constructor used in BroadcastRestService.addEndpoint
     */
    public Endpoint() {
        this.status = IAntMediaStreamHandler.BROADCAST_STATUS_CREATED;
    }

    public Endpoint(String endpointUrl, String type, String endpointServiceId, String status) {
        this();
        this.status = status;
        this.endpointUrl = endpointUrl;
        this.type = type;
        this.endpointServiceId = endpointServiceId;
    }

    public String getEndpointUrl() {
        return endpointUrl;
    }

    public void setEndpointUrl(String endpointUrl) {
        this.endpointUrl = endpointUrl;
    }

    public String getEndpointServiceId() {
        return endpointServiceId;
    }

    public void setEndpointServiceId(String endpointServiceId) {
        this.endpointServiceId = endpointServiceId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
