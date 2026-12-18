package uz.engageflow.api.v1;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import uz.engageflow.api.v1.EngagementDtos.TemplateDto;
import uz.engageflow.api.web.ApiEnvelope;
import uz.engageflow.kernel.PublicIds;
import uz.engageflow.platform.access.TenantPrincipal;
import uz.engageflow.platform.support.Validation;
import uz.engageflow.platform.template.TemplateService;
import uz.engageflow.platform.template.TemplateText;

@RestController
class TemplateController {

    private final TemplateService templates;

    TemplateController(TemplateService templates) {
        this.templates = templates;
    }

    /** Either {@code default_locale} + {@code contents} (all locales), or the single-locale {@code locale} + {@code content}. */
    record CreateBody(String name, String channel, String purpose, String defaultLocale, Map<String, String> contents,
                      String locale, String content) {
        TemplateService.Draft draft() {
            return TemplateController.draft(defaultLocale, contents, locale, content);
        }
    }

    record VersionBody(String defaultLocale, Map<String, String> contents, String locale, String content) {
        TemplateService.Draft draft() {
            return TemplateController.draft(defaultLocale, contents, locale, content);
        }
    }

    static TemplateService.Draft draft(String defaultLocale, Map<String, String> contents, String locale, String content) {
        if (contents == null && locale != null && content != null) {
            return new TemplateService.Draft(locale, Map.of(locale, content));
        }
        return new TemplateService.Draft(defaultLocale, contents);
    }

    record PreviewBody(String locale, Map<String, Object> context) {
    }

    @PostMapping("/v1/templates")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<TemplateDto> create(TenantPrincipal principal, @RequestBody CreateBody body) {
        return ApiEnvelope.of(TemplateDto.of(templates.create(principal, body.name(), body.channel(),
                body.purpose() == null ? "marketing" : body.purpose(), body.draft())));
    }

    @GetMapping("/v1/templates")
    ApiEnvelope.Success<List<TemplateDto>> list(TenantPrincipal principal,
                                                @RequestParam(required = false) String cursor,
                                                @RequestParam(required = false) Integer limit,
                                                @RequestParam(name = "include_archived", defaultValue = "false")
                                                boolean includeArchived) {
        return ApiEnvelope.page(templates.list(principal, cursor, Validation.limit(limit), includeArchived),
                TemplateDto::of);
    }

    @GetMapping("/v1/templates/{id}")
    ApiEnvelope.Success<TemplateDto> get(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(TemplateDto.of(templates.get(principal, PublicIds.parse("tpl", id))));
    }

    /** Edits are new immutable versions; launched campaigns keep the version they pinned. */
    @PostMapping("/v1/templates/{id}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    ApiEnvelope.Success<TemplateDto> addVersion(TenantPrincipal principal, @PathVariable String id,
                                                @RequestBody VersionBody body) {
        return ApiEnvelope.of(TemplateDto.of(templates.addVersion(principal, PublicIds.parse("tpl", id), body.draft())));
    }

    @PostMapping("/v1/templates/{id}/archive")
    ApiEnvelope.Success<TemplateDto> archive(TenantPrincipal principal, @PathVariable String id) {
        return ApiEnvelope.of(TemplateDto.of(templates.archive(principal, PublicIds.parse("tpl", id))));
    }

    @PostMapping("/v1/templates/{id}/preview")
    ApiEnvelope.Success<TemplateText.Rendered> preview(TenantPrincipal principal, @PathVariable String id,
                                                       @RequestBody PreviewBody body) {
        return ApiEnvelope.of(templates.preview(principal, PublicIds.parse("tpl", id), body.locale(), body.context()));
    }
}
