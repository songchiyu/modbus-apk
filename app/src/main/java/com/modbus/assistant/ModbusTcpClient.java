package com.modbus.assistant;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Modbus TCP 客户端（原生 Socket 实现，仅支持 TCP，不支持 RTU/串口）。
 * 支持功能码：FC01/02/03/04 读，FC05/06/15/16 写，FC23 读写多寄存器。
 */
public class ModbusTcpClient {
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private int transactionId = 0;

    public boolean connect(String host, int port, int timeoutMs) {
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            in = socket.getInputStream();
            out = socket.getOutputStream();
            return true;
        } catch (Exception e) {
            close();
            return false;
        }
    }

    public void disconnect() {
        close();
    }

    public boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    /** 设置读超时（SoTimeout），用于运行时调整轮询读等待 */
    public void setSocketTimeout(int ms) {
        try {
            if (socket != null && socket.isConnected()) {
                socket.setSoTimeout(ms);
            }
        } catch (Exception e) { /* ignore */ }
    }

    private synchronized int nextTransactionId() {
        transactionId = (transactionId + 1) & 0xFFFF;
        return transactionId;
    }

    private void close() {
        try { if (out != null) out.close(); } catch (Exception e) {}
        try { if (in != null) in.close(); } catch (Exception e) {}
        try { if (socket != null) socket.close(); } catch (Exception e) {}
        socket = null; in = null; out = null;
    }

    private void writeMbap(ByteArrayOutputStream bos, int tid) {
        bos.write((tid >> 8) & 0xFF);   // Transaction ID Hi
        bos.write(tid & 0xFF);          // Transaction ID Lo
        bos.write(0x00);                // Protocol ID Hi
        bos.write(0x00);                // Protocol ID Lo
        bos.write(0x00);                // Length Hi (placeholder)
        bos.write(0x00);                // Length Lo (placeholder)
    }

    private void fixLength(byte[] pdu) {
        int len = pdu.length - 6;
        pdu[4] = (byte)((len >> 8) & 0xFF);
        pdu[5] = (byte)(len & 0xFF);
    }

    // Build read request (FC01/02/03/04)
    private byte[] buildRequest(int slaveId, int functionCode, int startAddr, int count) {
        int tid = nextTransactionId();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        writeMbap(bos, tid);
        bos.write(slaveId & 0xFF);
        bos.write(functionCode & 0xFF);
        bos.write((startAddr >> 8) & 0xFF);
        bos.write(startAddr & 0xFF);
        bos.write((count >> 8) & 0xFF);
        bos.write(count & 0xFF);
        byte[] pdu = bos.toByteArray();
        fixLength(pdu);
        return pdu;
    }

    // Build write single register request (FC06)
    private byte[] buildWriteSingleRequest(int slaveId, int functionCode, int addr, int value) {
        int tid = nextTransactionId();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        writeMbap(bos, tid);
        bos.write(slaveId & 0xFF);
        bos.write(functionCode & 0xFF);
        bos.write((addr >> 8) & 0xFF);
        bos.write(addr & 0xFF);
        bos.write((value >> 8) & 0xFF);
        bos.write(value & 0xFF);
        byte[] pdu = bos.toByteArray();
        fixLength(pdu);
        return pdu;
    }

    // Build write single coil request (FC05)
    private byte[] buildWriteCoilRequest(int slaveId, int addr, boolean on) {
        int tid = nextTransactionId();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        writeMbap(bos, tid);
        bos.write(slaveId & 0xFF);
        bos.write(0x05);
        bos.write((addr >> 8) & 0xFF);
        bos.write(addr & 0xFF);
        bos.write(on ? 0xFF : 0x00);
        bos.write(0x00);
        byte[] pdu = bos.toByteArray();
        fixLength(pdu);
        return pdu;
    }

    // Build write multiple registers request (FC16)
    private byte[] buildWriteMultipleRequest(int slaveId, int addr, int[] values) {
        int tid = nextTransactionId();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int byteCount = values.length * 2;
        writeMbap(bos, tid);
        bos.write(slaveId & 0xFF);
        bos.write(0x10);
        bos.write((addr >> 8) & 0xFF);
        bos.write(addr & 0xFF);
        bos.write((values.length >> 8) & 0xFF);
        bos.write(values.length & 0xFF);
        bos.write(byteCount & 0xFF);
        for (int v : values) {
            bos.write((v >> 8) & 0xFF);
            bos.write(v & 0xFF);
        }
        byte[] pdu = bos.toByteArray();
        fixLength(pdu);
        return pdu;
    }

    // Build write multiple coils request (FC15)
    private byte[] buildWriteMultipleCoilsRequest(int slaveId, int addr, boolean[] values) {
        int tid = nextTransactionId();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int byteCount = (values.length + 7) / 8;
        writeMbap(bos, tid);
        bos.write(slaveId & 0xFF);
        bos.write(0x0F); // FC 15
        bos.write((addr >> 8) & 0xFF);
        bos.write(addr & 0xFF);
        bos.write((values.length >> 8) & 0xFF);
        bos.write(values.length & 0xFF);
        bos.write(byteCount & 0xFF);
        for (int b = 0; b < byteCount; b++) {
            int byteVal = 0;
            for (int bit = 0; bit < 8; bit++) {
                int idx = b * 8 + bit;
                if (idx < values.length && values[idx]) {
                    byteVal |= (1 << bit);
                }
            }
            bos.write(byteVal & 0xFF);
        }
        byte[] pdu = bos.toByteArray();
        fixLength(pdu);
        return pdu;
    }

    // Build read/write multiple registers request (FC23)
    private byte[] buildReadWriteRequest(int slaveId, int readAddr, int readCount,
                                         int writeAddr, int[] writeValues) {
        int tid = nextTransactionId();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int byteCount = writeValues.length * 2;
        writeMbap(bos, tid);
        bos.write(slaveId & 0xFF);
        bos.write(0x17); // FC 23
        bos.write((readAddr >> 8) & 0xFF);
        bos.write(readAddr & 0xFF);
        bos.write((readCount >> 8) & 0xFF);
        bos.write(readCount & 0xFF);
        bos.write((writeAddr >> 8) & 0xFF);
        bos.write(writeAddr & 0xFF);
        bos.write((writeValues.length >> 8) & 0xFF);
        bos.write(writeValues.length & 0xFF);
        bos.write(byteCount & 0xFF);
        for (int v : writeValues) {
            bos.write((v >> 8) & 0xFF);
            bos.write(v & 0xFF);
        }
        byte[] pdu = bos.toByteArray();
        fixLength(pdu);
        return pdu;
    }

    private byte[] sendAndReceive(byte[] request) throws Exception {
        out.write(request);
        out.flush();
        byte[] header = new byte[7];
        int total = 0;
        while (total < 7) {
            int r = in.read(header, total, 7 - total);
            if (r < 0) throw new Exception("Connection closed");
            total += r;
        }
        int dataLen = ((header[4] & 0xFF) << 8) | (header[5] & 0xFF);
        byte[] data = new byte[dataLen - 1];
        total = 0;
        while (total < data.length) {
            int r = in.read(data, total, data.length - total);
            if (r < 0) throw new Exception("Connection closed");
            total += r;
        }
        ByteArrayOutputStream full = new ByteArrayOutputStream();
        full.write(header);
        full.write(data);
        return full.toByteArray();
    }

    private void checkException(byte[] response) throws Exception {
        if ((response[7] & 0x80) != 0) {
            throw new Exception("Modbus exception code: " + (response[8] & 0xFF));
        }
    }

    public int[] readRegisters(int slaveId, int functionCode, int startAddr, int count) throws Exception {
        byte[] request = buildRequest(slaveId, functionCode, startAddr, count);
        byte[] response = sendAndReceive(request);
        checkException(response);
        int byteCount = response[8] & 0xFF;
        int[] result = new int[byteCount / 2];
        for (int i = 0; i < result.length; i++) {
            int hi = response[9 + i * 2] & 0xFF;
            int lo = response[10 + i * 2] & 0xFF;
            result[i] = (hi << 8) | lo;
        }
        return result;
    }

    public boolean[] readCoils(int slaveId, int functionCode, int startAddr, int count) throws Exception {
        byte[] request = buildRequest(slaveId, functionCode, startAddr, count);
        byte[] response = sendAndReceive(request);
        checkException(response);
        boolean[] result = new boolean[count];
        for (int i = 0; i < count; i++) {
            int byteIdx = 9 + i / 8;
            int bitIdx = i % 8;
            result[i] = ((response[byteIdx] >> bitIdx) & 0x01) == 1;
        }
        return result;
    }

    public void writeSingleRegister(int slaveId, int addr, int value) throws Exception {
        byte[] request = buildWriteSingleRequest(slaveId, 0x06, addr, value);
        byte[] response = sendAndReceive(request);
        checkException(response);
    }

    public void writeSingleCoil(int slaveId, int addr, boolean on) throws Exception {
        byte[] request = buildWriteCoilRequest(slaveId, addr, on);
        byte[] response = sendAndReceive(request);
        checkException(response);
    }

    public void writeMultipleRegisters(int slaveId, int addr, int[] values) throws Exception {
        byte[] request = buildWriteMultipleRequest(slaveId, addr, values);
        byte[] response = sendAndReceive(request);
        checkException(response);
    }

    public void writeMultipleCoils(int slaveId, int addr, boolean[] values) throws Exception {
        byte[] request = buildWriteMultipleCoilsRequest(slaveId, addr, values);
        byte[] response = sendAndReceive(request);
        checkException(response);
    }

    public int[] readWriteMultipleRegisters(int slaveId, int readAddr, int readCount,
                                            int writeAddr, int[] writeValues) throws Exception {
        byte[] request = buildReadWriteRequest(slaveId, readAddr, readCount, writeAddr, writeValues);
        byte[] response = sendAndReceive(request);
        checkException(response);
        int byteCount = response[8] & 0xFF;
        int[] result = new int[byteCount / 2];
        for (int i = 0; i < result.length; i++) {
            int hi = response[9 + i * 2] & 0xFF;
            int lo = response[10 + i * 2] & 0xFF;
            result[i] = (hi << 8) | lo;
        }
        return result;
    }
}
