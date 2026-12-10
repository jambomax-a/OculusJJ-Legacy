package com.oculus.jj.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.io.Serializable;

/**
 * DicomNode - リモートDICOMノード（PACSサーバ / DICOMwebサーバ等）を表すクラス
 *
 * HOROS-20240407のDicomNodeをJavaに移植し、DICOMweb (QIDO-RS / WADO-RS / STOW-RS) 設定を拡張
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class DicomNode implements Serializable {
    private static final long serialVersionUID = 2L;

    public enum ProtocolType {
        DIMSE,
        DICOMWEB
    }

    private String name;
    private String aeTitle;
    private String address;
    private int port;
    private String description;

    // 検索・取得の設定
    private boolean sendCGet = false;
    private boolean sendCPack = false; // パッキング（複数画像をまとめて送信）
    private boolean useWADO = false;
    private String wadoURL;

    // DICOMweb 設定
    private ProtocolType protocolType = ProtocolType.DIMSE;
    private String dicomWebBaseUrl;
    private String qidoPath;
    private String wadoPath;
    private String stowPath;
    private String authType = "NONE"; // NONE, BASIC, BEARER
    private String username;
    private String authSecret; // 生値または "env:ENV_VAR_NAME" 形式

    public DicomNode() {
    }

    public DicomNode(String name, String aeTitle, String address, int port) {
        this.name = name;
        this.aeTitle = aeTitle;
        this.address = address;
        this.port = port;
    }

    // Getter / Setter
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getAeTitle() {
        return aeTitle;
    }

    public void setAeTitle(String aeTitle) {
        this.aeTitle = aeTitle;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public boolean isSendCGet() {
        return sendCGet;
    }

    public void setSendCGet(boolean sendCGet) {
        this.sendCGet = sendCGet;
    }

    public boolean isSendCPack() {
        return sendCPack;
    }

    public void setSendCPack(boolean sendCPack) {
        this.sendCPack = sendCPack;
    }

    public boolean isUseWADO() {
        return useWADO;
    }

    public void setUseWADO(boolean useWADO) {
        this.useWADO = useWADO;
    }

    public String getWadoURL() {
        return wadoURL;
    }

    public void setWadoURL(String wadoURL) {
        this.wadoURL = wadoURL;
    }

    public ProtocolType getProtocolType() {
        return protocolType != null ? protocolType : ProtocolType.DIMSE;
    }

    public void setProtocolType(ProtocolType protocolType) {
        this.protocolType = protocolType != null ? protocolType : ProtocolType.DIMSE;
    }

    @JsonIgnore
    public boolean isDicomWeb() {
        return getProtocolType() == ProtocolType.DICOMWEB || useWADO;
    }

    public String getDicomWebBaseUrl() {
        return dicomWebBaseUrl;
    }

    public void setDicomWebBaseUrl(String dicomWebBaseUrl) {
        this.dicomWebBaseUrl = dicomWebBaseUrl;
    }

    @JsonIgnore
    public String effectiveDicomWebBaseUrl() {
        if (dicomWebBaseUrl != null && !dicomWebBaseUrl.trim().isEmpty()) {
            return dicomWebBaseUrl.trim();
        }
        return wadoURL != null ? wadoURL.trim() : "";
    }

    public String getQidoPath() {
        return qidoPath;
    }

    public void setQidoPath(String qidoPath) {
        this.qidoPath = qidoPath;
    }

    public String getWadoPath() {
        return wadoPath;
    }

    public void setWadoPath(String wadoPath) {
        this.wadoPath = wadoPath;
    }

    public String getStowPath() {
        return stowPath;
    }

    public void setStowPath(String stowPath) {
        this.stowPath = stowPath;
    }

    public String getAuthType() {
        return authType != null && !authType.trim().isEmpty() ? authType : "NONE";
    }

    public void setAuthType(String authType) {
        this.authType = authType != null && !authType.trim().isEmpty() ? authType : "NONE";
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getAuthSecret() {
        return authSecret;
    }

    public void setAuthSecret(String authSecret) {
        this.authSecret = authSecret;
    }

    /**
     * 認証シークレットを解決する。{@code env:VAR_NAME} 形式の場合は環境変数から取得する。
     */
    @JsonIgnore
    public String resolveAuthSecret() {
        if (authSecret == null) {
            return "";
        }
        String trimmed = authSecret.trim();
        if (trimmed.startsWith("env:") && trimmed.length() > 4) {
            String envVal = System.getenv(trimmed.substring(4).trim());
            return envVal != null ? envVal : "";
        }
        return trimmed;
    }

    @Override
    public String toString() {
        if (isDicomWeb()) {
            String url = effectiveDicomWebBaseUrl();
            return (name != null ? name : "") + " (DICOMweb: " + url + ")";
        }
        return name + " (" + aeTitle + "@" + address + ":" + port + ")";
    }
}
