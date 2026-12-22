package kmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonPrimitive;
import org.apache.commons.io.IOUtils;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Created by holger on 09.05.16.
 */

@MultipartConfig(
        fileSizeThreshold = 1024 * 1024,
        maxFileSize = 1024 * 1024 * 5,
        maxRequestSize = 1024 * 1024 * 5 * 5
)
public class EditServlet
    extends JsonServlet
{
    private static final String SESSION_UPLOADS_KEY = "kmap.uploads.edit";
    private Storage couch;

    @Override
    public void init() throws ServletException {
        super.init();
        couch = new Storage(properties);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) {
        try {
            Server.CLIENT.set(extractClient(req));

            if (authentication.handle(req, resp)) {
                String subject = req.getParameter("subject");
                String save = req.getParameter("save");
                String upload = req.getParameter("upload");
                if (save != null) {
                    authentication.checkRole(req, "teacher");
                    log("save topic = " + save);
                    String json = IOUtils.toString(new InputStreamReader(req.getInputStream(), StandardCharsets.UTF_8));
                    Upload.SessionUploads sessionUploads = Upload.SessionUploads.getOrCreate(req.getSession(), SESSION_UPLOADS_KEY);
                    String command = couch.storeTopic(subject, save, json, sessionUploads.snapshot());
                    if (command.startsWith("error:"))
                        sendError(req, resp, HttpServletResponse.SC_PRECONDITION_FAILED, command.substring("error:".length()));
                    else {
                        sessionUploads.clearAndDeleteFiles();
                        writeResponse(req, resp, new JsonPrimitive(command));
                    }
                }
                else if (upload != null) {
                    authentication.checkRole(req, "teacher");
                    log("upload file = " + upload);
                    Upload.SessionUploads sessionUploads = Upload.SessionUploads.getOrCreate(req.getSession(), SESSION_UPLOADS_KEY);
                    for (Part part : req.getParts()) {
                        String name = getFileName(part);
                        String type = part.getHeader("content-type");
                        Path path = Upload.writeTempUpload(part.getInputStream());
                        sessionUploads.put(name, new Upload(name, type, path));
                    }
                    writeResponse(req, resp, new JsonPrimitive(upload));
                }
            }
        }
        catch (Authentication.AuthException e) {
            sendError(req, resp, HttpServletResponse.SC_FORBIDDEN, e.getMissingRole());
        }
        catch (Exception e) {
            e.printStackTrace();
            sendError(req, resp, e);
        }
        finally {
            Server.CLIENT.remove();
        }
    }

    protected void doGet(HttpServletRequest req, HttpServletResponse resp) {
        try {
            Server.CLIENT.set(extractClient(req));

            req.setCharacterEncoding("UTF-8");
            String modules = req.getParameter("modules");
            String subject = req.getParameter("subject");
            String load = req.getParameter("load");
            String checks = req.getParameter("checks");
            String list = req.getParameter("list");
            String chapter = req.getParameter("chapter");
            if (modules != null) {
                log("modules = " + modules);
                JsonArray array = couch.loadModules();
                if (array != null)
                    writeResponse(req, resp, array);
            }
            else if (load != null) {
                log("load chapter = " + load);
                JsonArray array = couch.loadModule(subject, load);
                if (array != null)
                    writeResponse(req, resp, array);
            }
            else if (checks != null) {
                log("checks for subject = " + checks);
                JsonArray array = couch.checks(checks);
                if (array != null)
                    writeResponse(req, resp, array);
            }
            else if (list != null) {
                log("list topics of subject = " + list);
                JsonArray array = couch.list(list, chapter);
                if (array != null)
                    writeResponse(req, resp, array);
            }
        }
        catch (Exception e) {
            e.printStackTrace();
            sendError(req, resp, e);
        }
        finally {
            Server.CLIENT.remove();
        }
    }

    /*
    static protected void writeText(HttpServletRequest request, HttpServletResponse resp, String text) throws IOException {
        newSessionHeader(request, resp);
        corsHeaders(request, resp);
        resp.setContentType("text/plain");
        resp.setCharacterEncoding("utf-8");
        resp.getWriter().print(text);
    }
     */
}
