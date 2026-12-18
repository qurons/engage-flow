package uz.engageflow.api.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import uz.engageflow.kernel.ApplicationException;
import uz.engageflow.kernel.ErrorCode;
import uz.engageflow.platform.access.TenantPrincipal;

/** Lets controllers declare {@link TenantPrincipal} or {@link SignedInUser} parameters. */
@Configuration(proxyBeanMethods = false)
public class PrincipalArgumentResolver implements WebMvcConfigurer, HandlerMethodArgumentResolver {

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(this);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        Class<?> type = parameter.getParameterType();
        return type == TenantPrincipal.class || type == SignedInUser.class;
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mav, NativeWebRequest webRequest,
                                  WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        if (parameter.getParameterType() == SignedInUser.class) {
            Object user = request.getAttribute(AuthAttributes.USER);
            if (user == null) {
                throw new ApplicationException(ErrorCode.PERMISSION_DENIED, "This endpoint requires a signed-in user");
            }
            return user;
        }
        Object principal = request.getAttribute(AuthAttributes.PRINCIPAL);
        if (principal == null) {
            if (request.getAttribute(AuthAttributes.USER) != null) {
                throw new ApplicationException(ErrorCode.VALIDATION_ERROR, "Request validation failed",
                        List.of(new ApplicationException.FieldIssue(AuthAttributes.ORGANIZATION_HEADER, "required")));
            }
            throw new ApplicationException(ErrorCode.AUTHENTICATION_REQUIRED, "Authentication required");
        }
        return principal;
    }
}
