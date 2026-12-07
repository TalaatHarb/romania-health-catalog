package net.talaatharb.healthcatalog.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;

import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import org.springframework.web.server.ResponseStatusException;

import lombok.RequiredArgsConstructor;
import net.talaatharb.healthcatalog.api.ProtocolImportController;
import net.talaatharb.healthcatalog.dto.ProtocolImportRequestDto;

@ControllerAdvice(assignableTypes = ProtocolImportController.class)
@RequiredArgsConstructor
public class ProtocolImportRequestAdvice extends RequestBodyAdviceAdapter {
	private static final int MAX_BODY_BYTES = 128 * 1024;
	private final UploadSecretVerifier secrets;

	@Override
	public boolean supports(MethodParameter parameter, Type type, Class<? extends HttpMessageConverter<?>> converter) {
		return parameter.getParameterType() == ProtocolImportRequestDto.class;
	}

	@Override
	public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter, Type type,
			Class<? extends HttpMessageConverter<?>> converter) throws IOException {
		secrets.verify(message.getHeaders().getFirst(UploadSecretVerifier.UPLOAD_SECRET));
		if (message.getHeaders().getContentLength() > MAX_BODY_BYTES) throw tooLarge();
		byte[] body = message.getBody().readNBytes(MAX_BODY_BYTES + 1);
		if (body.length > MAX_BODY_BYTES) throw tooLarge();
		return new HttpInputMessage() {
			@Override
			public InputStream getBody() { return new ByteArrayInputStream(body); }
			@Override
			public HttpHeaders getHeaders() { return message.getHeaders(); }
		};
	}

	private ResponseStatusException tooLarge() {
		return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Protocol import request exceeds 128 KiB");
	}
}
