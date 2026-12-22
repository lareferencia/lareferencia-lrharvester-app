package org.lareferencia.backend.api.v5;

import org.lareferencia.core.transfer.NetworkAttributeProfiles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class ApiV5AttributeProfileService extends NetworkAttributeProfiles {
    public ApiV5AttributeProfileService(ResourceLoader loader, ObjectMapper json,
            @Value("${api-v5.attribute-profiles-location:file:config/attribute-profiles}") String location) {
        super(loader, json, location);
    }

    @Override
    protected RuntimeException invalid(String code, String message) {
        HttpStatus status = "ATTRIBUTE_PROFILE_NOT_FOUND".equals(code)
                ? HttpStatus.NOT_FOUND : HttpStatus.UNPROCESSABLE_ENTITY;
        return new ApiV5Exception(status, code, message);
    }
}
