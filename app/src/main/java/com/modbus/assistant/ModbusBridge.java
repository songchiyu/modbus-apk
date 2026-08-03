package com.modbus.assistant;

import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * JS ↔ 原生 Modbus 桥。
 * 回调契约（window 上的全局函数，所有回调第一个参数是 reqId）：
 *   onModbusStatus(reqId, status, msg)        — reqId=0 表示连接级事件
 *   onModbusData(reqId, slaveId, fc, addr, count, jsonArray)
 *   onModbusError(reqId, msg)
 *   onModbusWriteOk(reqId, msg)
 */
public class ModbusBridge {
    private static final String TAG = "ModbusBridge";
    private ModbusTcpClient client = new ModbusTcpClient();
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private Handler mainHandler = new Handler(Looper.getMainLooper());
    private Callback callback;
    private AtomicInteger reqIdGen = new AtomicInteger(1);
    private volatile boolean paused = false;
    private volatile int savedSlaveId = 1;

    public interface Callback {
        void evaluateJavascript(String script);
    }

    public ModbusBridge(Callback callback) {
        this.callback = callback;
    }

    private int nextReqId() {
        return reqIdGen.getAndIncrement() & 0x7FFFFFFF;
    }

    private void runOnUI(String js) {
        mainHandler.post(() -> {
            if (callback != null) {
                callback.evaluateJavascript(js);
            }
        });
    }

    /** 转义字符串用于安全嵌入 JS 字符串字面量 */
    private String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"")
               .replace("\n", "\\n").replace("\r", "\\r");
    }

    @JavascriptInterface
    public void connect(final String ip, final int port, final int slaveId, final int timeoutMs) {
        savedSlaveId = slaveId;
        executor.execute(() -> {
            boolean ok = client.connect(ip, port, timeoutMs);
            if (ok) {
                Log.d(TAG, "Connected to " + ip + ":" + port + " slave=" + slaveId);
                runOnUI("onModbusStatus(0,'connected','已连接 " + esc(ip) + ":" + port + " 从站#" + slaveId + "')");
            } else {
                Log.e(TAG, "Connection failed: " + ip + ":" + port);
                runOnUI("onModbusStatus(0,'error','连接失败: " + esc(ip) + ":" + port + "，请检查IP和端口')");
            }
        });
    }

    @JavascriptInterface
    public void disconnect() {
        executor.execute(() -> {
            client.disconnect();
            runOnUI("onModbusStatus(0,'disconnected','已断开')");
        });
    }

    @JavascriptInterface
    public void isConnected() {
        executor.execute(() -> {
            boolean c = client.isConnected();
            runOnUI("onModbusStatus(0,'" + (c ? "connected" : "disconnected") + "','" + (c ? "socket活跃" : "socket已断开") + "')");
        });
    }

    /** 单次读取，JS 传 reqId 用于回调匹配 */
    @JavascriptInterface
    public void read(final int reqId, final int slaveId, final int fc, final int addr, final int count) {
        executor.execute(() -> {
            if (paused) return;
            try {
                String json = doRead(slaveId, fc, addr, count);
                runOnUI("onModbusData(" + reqId + "," + slaveId + "," + fc + "," + addr + "," + count + "," + json + ")");
            } catch (Exception e) {
                Log.e(TAG, "Read failed: " + e.getMessage());
                runOnUI("onModbusError(" + reqId + ",'读取失败: " + esc(e.getMessage()) + "')");
            }
        });
    }

    /**
     * 批量读取：JS 传 JSON 数组 [{id,slaveId,fc,addr,count}, ...]
     * 顺序读取每组，每组用其 id 作为 reqId 回调；单组失败不影响其它组。
     */
    @JavascriptInterface
    public void readBatch(final String jsonSpec) {
        executor.execute(() -> {
            if (paused) return;
            try {
                JSONArray arr = new JSONArray(jsonSpec);
                for (int i = 0; i < arr.length(); i++) {
                    if (paused) return;
                    JSONObject g = arr.getJSONObject(i);
                    int gid = g.optInt("id", nextReqId());
                    int slaveId = g.optInt("slaveId", savedSlaveId);
                    int fc = g.optInt("fc", 3);
                    int addr = g.optInt("addr", 0);
                    int count = g.optInt("count", 1);
                    try {
                        String json = doRead(slaveId, fc, addr, count);
                        runOnUI("onModbusData(" + gid + "," + slaveId + "," + fc + "," + addr + "," + count + "," + json + ")");
                    } catch (Exception e) {
                        Log.e(TAG, "readBatch group " + gid + " failed: " + e.getMessage());
                        runOnUI("onModbusError(" + gid + ",'读取失败 FC" + fc + " @" + addr + " ×" + count + ": " + esc(e.getMessage()) + "')");
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "readBatch parse failed: " + e.getMessage());
                runOnUI("onModbusError(0,'批量读取参数错误: " + esc(e.getMessage()) + "')");
            }
        });
    }

    private String doRead(int slaveId, int fc, int addr, int count) throws Exception {
        StringBuilder json = new StringBuilder("[");
        if (fc == 1 || fc == 2) {
            boolean[] coils = client.readCoils(slaveId, fc, addr, count);
            for (int i = 0; i < coils.length; i++) {
                if (i > 0) json.append(",");
                json.append("{\"addr\":").append(addr + i)
                    .append(",\"raw\":").append(coils[i] ? 1 : 0)
                    .append(",\"bit\":true}");
            }
        } else {
            int[] values = client.readRegisters(slaveId, fc, addr, count);
            for (int i = 0; i < values.length; i++) {
                if (i > 0) json.append(",");
                json.append("{\"addr\":").append(addr + i)
                    .append(",\"raw\":").append(values[i] & 0xFFFF).append("}");
            }
        }
        json.append("]");
        return json.toString();
    }

    @JavascriptInterface
    public void writeRegister(final int reqId, final int slaveId, final int addr, final int value) {
        executor.execute(() -> {
            try {
                client.writeSingleRegister(slaveId, addr, value);
                runOnUI("onModbusWriteOk(" + reqId + ",'写入成功 FC06 @" + addr + " = " + value + "')");
            } catch (Exception e) {
                Log.e(TAG, "Write failed: " + e.getMessage());
                runOnUI("onModbusError(" + reqId + ",'写入失败: " + esc(e.getMessage()) + "')");
            }
        });
    }

    @JavascriptInterface
    public void writeCoil(final int reqId, final int slaveId, final int addr, final boolean on) {
        executor.execute(() -> {
            try {
                client.writeSingleCoil(slaveId, addr, on);
                runOnUI("onModbusWriteOk(" + reqId + ",'写入成功 FC05 @" + addr + " = " + (on ? "ON" : "OFF") + "')");
            } catch (Exception e) {
                Log.e(TAG, "Write coil failed: " + e.getMessage());
                runOnUI("onModbusError(" + reqId + ",'写入失败: " + esc(e.getMessage()) + "')");
            }
        });
    }

    @JavascriptInterface
    public void writeMultipleRegisters(final int reqId, final int slaveId, final int addr, final String valuesStr) {
        executor.execute(() -> {
            try {
                String[] parts = valuesStr.split(",");
                int[] values = new int[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    values[i] = Integer.parseInt(parts[i].trim()) & 0xFFFF;
                }
                client.writeMultipleRegisters(slaveId, addr, values);
                runOnUI("onModbusWriteOk(" + reqId + ",'写入成功 FC16 @" + addr + " ×" + values.length + "')");
            } catch (Exception e) {
                Log.e(TAG, "Write multiple failed: " + e.getMessage());
                runOnUI("onModbusError(" + reqId + ",'写入失败: " + esc(e.getMessage()) + "')");
            }
        });
    }

    @JavascriptInterface
    public void writeMultipleCoils(final int reqId, final int slaveId, final int addr, final String valuesStr) {
        executor.execute(() -> {
            try {
                String[] parts = valuesStr.split(",");
                boolean[] values = new boolean[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    String s = parts[i].trim().toLowerCase();
                    values[i] = s.equals("1") || s.equals("true") || s.equals("on") || s.equals("yes");
                }
                client.writeMultipleCoils(slaveId, addr, values);
                runOnUI("onModbusWriteOk(" + reqId + ",'写入成功 FC15 @" + addr + " ×" + values.length + "')");
            } catch (Exception e) {
                Log.e(TAG, "Write multiple coils failed: " + e.getMessage());
                runOnUI("onModbusError(" + reqId + ",'写入失败: " + esc(e.getMessage()) + "')");
            }
        });
    }

    /** 生命周期：暂停轮询（不断开 socket） */
    public void pausePolling() {
        paused = true;
    }

    public void resumePolling() {
        paused = false;
    }

    public void shutdown() {
        paused = true;
        executor.execute(() -> client.disconnect());
        executor.shutdownNow();
    }
}
