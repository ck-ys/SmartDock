package org.dromara.common.encrypt.filter;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.encrypt.utils.EncryptUtils;
import org.springframework.http.MediaType;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 解密请求参数工具类
 *
 * @author wdhcr
 */
public class DecryptRequestBodyWrapper extends HttpServletRequestWrapper {

    /**
     * 加密请求体的上限：1 MB（第三轮多审 dspro P1-1，2026-12-06）。
     *
     * <p>走这条路的只有带 {@code @ApiEncrypt} 的几个接口（改密码、加 / 改用户和单位），请求体都是几 KB 的 JSON。
     * {@link CryptoFilter} 排在所有过滤器的最前面、又是按「请求头带没带钥匙」来分的，而加密用的公钥随前端公开发布，
     * 谁都能造一个这样的请求头——不设上限，等于任何人往任何地址发一个大请求体，后端都得先把它整个读进内存再说不
     * （上限只有 Web 容器的 1 GB）。</p>
     */
    public static final int MAX_BODY_BYTES = 1024 * 1024;

    /** 请求体超过 {@link #MAX_BODY_BYTES}：{@link CryptoFilter} 据此回 413，和「解密失败」区分开 */
    public static final class BodyTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        private BodyTooLargeException() {
            super("加密接口的请求体太大：最多 " + (MAX_BODY_BYTES >> 20) + " MB");
        }
    }

    private final byte[] body;

    public DecryptRequestBodyWrapper(HttpServletRequest request, String privateKey, String headerFlag) throws IOException {
        super(request);
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            // 声明的大小已经超了：钥匙不解、请求体不读
            throw new BodyTooLargeException();
        }
        // 获取 AES 密码 采用 RSA 加密
        String headerRsa = request.getHeader(headerFlag);
        String decryptAes = EncryptUtils.decryptByRsa(headerRsa, privateKey);
        // 解密 AES 密码
        String aesPassword = EncryptUtils.decryptByBase64(decryptAes);
        request.setCharacterEncoding(Constants.UTF8);
        byte[] readBytes = readBounded(request.getInputStream());
        String requestBody = new String(readBytes, StandardCharsets.UTF_8);
        // 解密 body 采用 AES 加密
        String decryptBody = EncryptUtils.decryptByAes(requestBody, aesPassword);
        body = decryptBody.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 把请求体读进内存，最多读到 {@link #MAX_BODY_BYTES}：没带 Content-Length（分块发送）或声明的大小撒了谎的，
     * 读到上限就停——不是读完再判。多读的那一小块（不到 8 KB）是为了确认「确实还有」。
     */
    static byte[] readBounded(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(chunk)) > 0) {
            total += n;
            if (total > MAX_BODY_BYTES) {
                throw new BodyTooLargeException();
            }
            buf.write(chunk, 0, n);
        }
        return buf.toByteArray();
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream()));
    }


    @Override
    public int getContentLength() {
        return body.length;
    }

    @Override
    public long getContentLengthLong() {
        return body.length;
    }

    @Override
    public String getContentType() {
        return MediaType.APPLICATION_JSON_VALUE;
    }


    @Override
    public ServletInputStream getInputStream() {
        final ByteArrayInputStream bais = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                return bais.read();
            }

            @Override
            public int available() {
                return body.length;
            }

            @Override
            public boolean isFinished() {
                return false;
            }

            @Override
            public boolean isReady() {
                return false;
            }

            @Override
            public void setReadListener(ReadListener readListener) {

            }
        };
    }
}
