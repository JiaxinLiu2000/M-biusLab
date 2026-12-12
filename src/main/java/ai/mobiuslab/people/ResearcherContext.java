package ai.mobiuslab.people;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Resolves the researcher of the current HTTP request from the {@code X-Mobius-Researcher} header (or the
 * {@code researcher} query parameter for EventSource clients that cannot set headers); default {@code user}.
 */
@Component
public class ResearcherContext {

    /** Identity header sent by every frontend request. */
    public static final String HEADER = "X-Mobius-Researcher";
    /** Query-parameter fallback (SSE / EventSource). */
    public static final String PARAM = "researcher";
    private static final String ATTR = ResearcherContext.class.getName() + ".researcher";

    private final ResearcherService service;

    /** Creates the resolver. */
    public ResearcherContext(ResearcherService service) {
        this.service = service;
    }

    /** Raw identity of the current request (header, then query parameter), or the default id outside requests. */
    public static String currentId() {
        HttpServletRequest req = request();
        if (req == null) {
            return Researcher.DEFAULT_ID;
        }
        String id = req.getHeader(HEADER);
        if (id == null || id.isBlank()) {
            id = req.getParameter(PARAM);
        }
        return id == null || !ResearcherService.ID.matcher(id.trim()).matches() ? Researcher.DEFAULT_ID : id.trim();
    }

    /** The current researcher, resolved once per request (auto-registers unknown ids). */
    public Researcher current() {
        HttpServletRequest req = request();
        if (req != null && req.getAttribute(ATTR) instanceof Researcher cached) {
            return cached;
        }
        Researcher r = service.resolve(currentId());
        if (req != null) {
            req.setAttribute(ATTR, r);
        }
        return r;
    }

    private static HttpServletRequest request() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes s ? s.getRequest() : null;
    }
}
