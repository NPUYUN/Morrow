package com.mall4j.cloud.common.security.filter;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.util.StrUtil;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.auth.feign.TokenFeignClient;
import com.mall4j.cloud.api.rbac.constant.HttpMethodEnum;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.constant.Auth;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.handler.HttpHandler;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.security.adapter.AuthConfigAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.util.UriUtils;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Objects;

/**
 * 授权过滤，只要实现AuthConfigAdapter接口，添加对应路径即可：
 *
 * @author FrozenWatermelon
 * @date 2020/7/11
 */
@Component
public class AuthFilter implements Filter {

	private static Logger logger = LoggerFactory.getLogger(AuthFilter.class);

	@Autowired
	private AuthConfigAdapter authConfigAdapter;

	@Autowired
	private HttpHandler httpHandler;

	@Autowired
	private TokenFeignClient tokenFeignClient;

	@Autowired
	private PermissionFeignClient permissionFeignClient;

	@Autowired
	private FeignInsideAuthConfig feignInsideAuthConfig;

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		HttpServletRequest req = (HttpServletRequest) request;
		HttpServletResponse resp = (HttpServletResponse) response;
		String path = authorizationPath(req.getRequestURI());
		if (path == null) {
			ServerResponseEntity<Object> forbidden = new ServerResponseEntity<>();
			forbidden.setCode("FORBIDDEN");
			forbidden.setMsg("请求路径不受支持");
			httpHandler.printServerResponseToWeb(forbidden);
			return;
		}

		if (!feignRequestCheck(req, path)) {
			httpHandler.printServerResponseToWeb(ServerResponseEntity.fail(ResponseEnum.UNAUTHORIZED));
			return;
		}

		if (Auth.CHECK_TOKEN_URI.equals(path)) {
			chain.doFilter(req, resp);
			return;
		}


		List<String> excludePathPatterns = authConfigAdapter.excludePathPatterns();

		// 如果匹配不需要授权的路径，就不需要校验是否需要授权
		if (CollectionUtil.isNotEmpty(excludePathPatterns)) {
			for (String excludePathPattern : excludePathPatterns) {
				AntPathMatcher pathMatcher = new AntPathMatcher();
				if (pathMatcher.match(excludePathPattern, path)) {
					// Public reads can carry a validated identity for request-local member prices.
					// Internal calls and login/SMS writes keep their separate authentication boundary.
					String optional=req.getHeader("Authorization");
					if (("GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()))
							&& pathMatcher.match("/**/ua/**",path) && StrUtil.isNotBlank(optional)) {
						var checked=tokenFeignClient.checkToken(optional);
						if(checked==null || !checked.isSuccess() || checked.getData()==null){httpHandler.printServerResponseToWeb(ServerResponseEntity.fail(ResponseEnum.UNAUTHORIZED));return;}
						resp.setHeader("Cache-Control","private, no-store");
						try { AuthUserContext.set(checked.getData());chain.doFilter(req,resp); }
						finally { AuthUserContext.clean(); }
						return;
					}
					chain.doFilter(req, resp);
					return;
				}
			}
		}

		String accessToken = req.getHeader("Authorization");

		if (StrUtil.isBlank(accessToken)) {
			httpHandler.printServerResponseToWeb(ServerResponseEntity.fail(ResponseEnum.UNAUTHORIZED));
			return;
		}

		// 校验token，并返回用户信息
		ServerResponseEntity<UserInfoInTokenBO> userInfoInTokenVoServerResponseEntity = tokenFeignClient
				.checkToken(accessToken);
		if (userInfoInTokenVoServerResponseEntity == null || !userInfoInTokenVoServerResponseEntity.isSuccess()
				|| userInfoInTokenVoServerResponseEntity.getData() == null) {
			httpHandler.printServerResponseToWeb(ServerResponseEntity.fail(ResponseEnum.UNAUTHORIZED));
			return;
		}

		UserInfoInTokenBO userInfoInToken = userInfoInTokenVoServerResponseEntity.getData();

		// 需要用户角色权限，就去根据用户角色权限判断是否
		if (!checkRbac(userInfoInToken, path, req.getMethod())) {
			ServerResponseEntity<Object> forbidden = new ServerResponseEntity<>();
			forbidden.setCode("FORBIDDEN");
			forbidden.setMsg("当前账号无权访问该资源");
			httpHandler.printServerResponseToWeb(forbidden);
			return;
		}

		try {
			// 保存上下文
			AuthUserContext.set(userInfoInToken);

			chain.doFilter(req, resp);
		}
		finally {
			AuthUserContext.clean();
		}

	}

	private boolean feignRequestCheck(HttpServletRequest req, String uri) {
		String internalPrefix = FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/";
		// Every service-to-service route is protected before the public/ignore-path checks.
		if (!uri.startsWith(internalPrefix)) {
			return true;
		}
		String feignInsideSecret = req.getHeader(feignInsideAuthConfig.getKey());

		String expectedSecret = feignInsideAuthConfig.getSecret();
		if (StrUtil.isBlank(feignInsideSecret) || StrUtil.isBlank(expectedSecret)
				|| !MessageDigest.isEqual(feignInsideSecret.getBytes(StandardCharsets.UTF_8),
				expectedSecret.getBytes(StandardCharsets.UTF_8))) {
			return false;
		}
		List<String> ips = feignInsideAuthConfig.getIps();
		// Use the socket peer address. X-Forwarded-For is user-controlled unless a trusted proxy rewrites it.
		String remoteIp = req.getRemoteAddr();
		boolean hasAllowList = ips != null && ips.stream().anyMatch(StrUtil::isNotBlank);
		if (hasAllowList && ips.stream().filter(StrUtil::isNotBlank).noneMatch(ip -> ip.trim().equals(remoteIp))) {
			logger.warn("internal request rejected by IP allowlist, remoteIp={}", remoteIp);
			return false;
		}
		return true;
	}

	/**
	 * 用户角色权限校验
	 * @param uri uri
	 * @return 是否校验成功
	 */
	public boolean checkRbac(UserInfoInTokenBO userInfoInToken, String uri, String method) {
		uri = authorizationPath(uri);
		if (uri == null) return false;
		// The legacy lock CRUD routes are retired. Reservations are only changed through the protected order flow.
		if (uri != null && uri.matches("^(/[^/]+)*/(a|admin)/sku_stock_lock(/.*)?$")) {
			return false;
		}
		if (userInfoInToken == null || userInfoInToken.getUserId() == null
				|| !isSystemTypeAllowed(userInfoInToken.getSysType(), uri, method)) {
			return false;
		}
		// FILE-001..004 operate on token-owned objects; the file service checks scene,
		// owner identity and tenant. No management permission or other /a route is inherited.
		if (isFileSelfOperation(uri, method)) {
			return !Objects.equals(SysTypeEnum.MULTISHOP.value(), userInfoInToken.getSysType())
					|| (userInfoInToken.getTenantId() != null && userInfoInToken.getTenantId() > 0);
		}
		// A valid session can always revoke itself or change its own password. These
		// controllers derive the target identity from AuthUserContext, not request IDs.
		if (("POST".equalsIgnoreCase(method)
				&& ("/login_out".equals(uri) || "/mall4cloud_auth/login_out".equals(uri)))
				|| ("PUT".equalsIgnoreCase(method)
				&& ("/update_password".equals(uri) || "/mall4cloud_auth/update_password".equals(uri)))) {
			return true;
		}
		// ADM-SESSION-01 is an authenticated self-read. It intentionally does not
		// require a management menu permission, and the controller only uses token identity.
		if ("GET".equalsIgnoreCase(method)
				&& ("/session".equals(uri) || "/mall4cloud_rbac/session".equals(uri))) {
			return !Objects.equals(SysTypeEnum.MULTISHOP.value(), userInfoInToken.getSysType())
					|| (userInfoInToken.getTenantId() != null && userInfoInToken.getTenantId() > 0);
		}
		if (uri.matches("^(/mall4cloud_rbac)?/session(/.*)?$")) return false;
		// RBAC self-session is the only public RBAC read. Consumers must not inherit
		// the legacy default-allow branch for role/menu management routes.
		if (isRbacManagementPath(uri)
				&& !Objects.equals(SysTypeEnum.PLATFORM.value(), userInfoInToken.getSysType())
				&& !Objects.equals(SysTypeEnum.MULTISHOP.value(), userInfoInToken.getSysType())) {
			return false;
		}

		if (!Objects.equals(SysTypeEnum.PLATFORM.value(), userInfoInToken.getSysType())
				&& !Objects.equals(SysTypeEnum.MULTISHOP.value(), userInfoInToken.getSysType())) {
			return true;
		}

		if (Objects.equals(SysTypeEnum.MULTISHOP.value(), userInfoInToken.getSysType())
				&& userInfoInToken.getTenantId() == null) {
			return false;
		}
		HttpMethodEnum httpMethod;
		try {
			httpMethod = HttpMethodEnum.valueOf(method.toUpperCase());
		} catch (RuntimeException exception) {
			return false;
		}
		ServerResponseEntity<Boolean> booleanServerResponseEntity = permissionFeignClient
				.checkPermission(userInfoInToken.getUserId(), userInfoInToken.getSysType(), uri,
						userInfoInToken.getIsAdmin(), userInfoInToken.getTenantId(),
						httpMethod.value());

		if (!booleanServerResponseEntity.isSuccess()) {
			return false;
		}

		return booleanServerResponseEntity.getData();
	}

	private String authorizationPath(String uri) {
		if (StrUtil.isBlank(uri) || !uri.startsWith("/")) return null;
		String path;
		try {
			path = UriUtils.decode(uri, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException exception) {
			return null;
		}
		// MVC decodes paths and removes matrix parameters. Authorize the decoded path,
		// and reject ambiguous forms before public exclusions or internal authentication.
		if (path.contains(";") || path.contains("\\") || path.contains("%") || path.contains("//")
				|| path.matches(".*(?:^|/)\\.{1,2}(?:/|$).*")
				|| path.chars().anyMatch(Character::isISOControl)) return null;
		return path;
	}

	private boolean isFileSelfOperation(String uri, String method) {
		if (uri == null || method == null) return false;
		if ("POST".equalsIgnoreCase(method)) {
			return uri.matches("^(/mall4cloud_biz)?/a/files/(upload-ticket|[1-9][0-9]{0,18}/complete)$");
		}
		return ("GET".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method))
				&& uri.matches("^(/mall4cloud_biz)?/a/files/[1-9][0-9]{0,18}$");
	}

	private boolean isSystemTypeAllowed(Integer sysType, String uri, String method) {
		if (sysType == null || StrUtil.isBlank(uri)) return false;
		if (!Objects.equals(sysType, SysTypeEnum.ORDINARY.value())
				&& !Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())
				&& !Objects.equals(sysType, SysTypeEnum.PLATFORM.value())) return false;
		if (isFileSelfOperation(uri, method)) return true;
		AntPathMatcher matcher = new AntPathMatcher();
		if (matcher.match("/admin/**", uri) || matcher.match("/**/admin/**", uri)) {
			if (!Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())
					&& !Objects.equals(sysType, SysTypeEnum.PLATFORM.value())) return false;
			if (uri.endsWith("/admin/spu/platform_page")) {
				return Objects.equals(sysType, SysTypeEnum.PLATFORM.value());
			}
		}
		if ((matcher.match("/m/**", uri) || matcher.match("/**/m/**", uri))
				&& !Objects.equals(sysType, SysTypeEnum.MULTISHOP.value())) return false;
		if ((matcher.match("/platform/**", uri) || matcher.match("/**/platform/**", uri))
				&& !Objects.equals(sysType, SysTypeEnum.PLATFORM.value())) return false;
		if (uri.matches("^(/[^/]+)*/(sys_user|sys_config)(/.*)?$")
				&& !Objects.equals(sysType, SysTypeEnum.PLATFORM.value())) return false;
		if ((matcher.match("/a/**", uri) || matcher.match("/**/a/**", uri))
				&& !Objects.equals(sysType, SysTypeEnum.ORDINARY.value())) return false;
		return true;
	}

	private boolean isRbacManagementPath(String uri) {
		return uri.matches("^(/mall4cloud_rbac)?/(role|menu|menu_permission)(/.*)?$");
	}

}
