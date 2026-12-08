package xyz.elemental.api.expath.pkg.mgmt;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.EXistException;
import org.exist.dom.QName;
import org.exist.dom.memtree.DocumentImpl;
import org.exist.dom.memtree.ElementImpl;
import org.exist.dom.memtree.InMemoryNodeSet;
import org.exist.dom.memtree.NodeImpl;
import org.exist.http.servlets.AbstractExistHttpServlet;
import org.exist.repo.Deployment;
import org.exist.repo.ExistRepository;
import org.exist.security.Subject;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.util.io.InputStreamUtil;
import org.exist.util.io.TemporaryFileManager;
import org.exist.util.serializer.SAXSerializer;
import org.exist.util.serializer.SerializerPool;
import org.exist.util.serializer.json.JSONNode;
import org.exist.util.serializer.json.JSONObject;
import org.exist.util.serializer.json.JSONSimpleProperty;
import org.exist.xquery.NameTest;
import org.exist.xquery.XPathException;
import org.exist.xquery.util.DocUtils;
import org.exist.xquery.value.SequenceIterator;
import org.exist.xquery.value.Type;
import org.expath.pkg.repo.*;
import org.expath.pkg.repo.Package;
import org.expath.pkg.repo.tui.BatchUserInteraction;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.AttributesImpl;
import xyz.elemental.mediatype.MediaType;

import javax.annotation.Nullable;
import javax.xml.XMLConstants;
import javax.xml.transform.OutputKeys;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

import static org.exist.util.StringUtil.nullIfEmpty;

// My servlet is built on Elemental's servlet, so I get its tools
public class ExpathPkgMgmtServlet extends AbstractExistHttpServlet {
    // It writes messages into Elemental's log file
    private static final Logger LOG = LogManager.getLogger(ExpathPkgMgmtServlet.class);

    private static final Properties DEFAULT_PROPERTIES = new Properties();

    // The settings for the XML writer
    static {
        DEFAULT_PROPERTIES.setProperty(OutputKeys.INDENT, "yes");
        DEFAULT_PROPERTIES.setProperty(OutputKeys.MEDIA_TYPE, MediaType.APPLICATION_XML);
    }

    // The spec's namespaces and prefix
    private static final String PKG_API_NS = "http://ns.elemental.xyz/expath/pkg-api";
    private static final String PKG_NS = "http://expath.org/ns/pkg";

    private static final String PACKAGE_LIST_ELEMENT = "package-list";
    private static final String PACKAGE_ELEMENT = "package";
    private static final String DETAIL_LITE = "lite";


    private static final String SPEC_ATTR = "spec";
    private static final String NAME_ATTR = "name";
    private static final String ABBREV_ATTR = "abbrev";
    private static final String VERSION_ATTR = "version";
    private static final String PACKAGES_PROPERTY = "packages";
    private static final String PKG_SPEC_VERSION = "1.0";
    private static final String DETAIL_MEDIUM = "medium";
    private static final String DETAIL_FULL = "full";
    private static final QName DEPENDENCY_ELEMENT = new QName("dependency", PKG_NS);
    private static final QName TITLE_ELEMENT = new QName("title", PKG_NS);
    private static final String PACKAGE_ATTR = "package";
    private static final String PROCESSOR_ATTR = "processor";
    private static final String VERSIONS_ATTR = "versions";
    private static final String SEMVER_ATTR = "semver";
    private static final String SEMVER_MIN_ATTR = "semver-min";
    private static final String SEMVER_MAX_ATTR = "semver-max";
    private static final String LOCATION_HEADER = "Location";
    private static final String REPLACED_PACKAGE_HEADER = "X-Replaced-Package";


    @Override
    public Logger getLog() {
        return LOG;
    }

    @Override
    protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {

        // authenticate the user
        final Subject user = authenticate(request, response);
        if (user == null) {
            // You now get a HTTP Authentication challenge if there is no user
            return;
        }
        // process the request and a connection for this user
        try (final DBBroker broker = getPool().get(Optional.of(user));
             final Txn transaction = getPool().getTransactionManager().beginTransaction()) {

            final Optional<ExistRepository> repo = broker.getBrokerPool().getExpathRepo();

            if (repo.isPresent()) {
                final String accept = request.getHeader("Accept");
                final String detailParam = request.getParameter("detail");
                final String detail;
                if (detailParam == null) {
                    detail = DETAIL_LITE;
                } else {
                    detail = detailParam;
                }
//                // read the path of the address
                final String path = request.getPathInfo();
                // if there is nothing after part it is the list
                if (path == null || path.isEmpty() || "/".equals(path)) {
                    if (accept != null && accept.startsWith(MediaType.APPLICATION_XML)) {
                        writePackageListXml(response, getContainerEncoding(), broker, repo.get(), detail);
                    } else if (accept != null && accept.startsWith(MediaType.APPLICATION_JSON)) {
                        writePackageListJson(response, getContainerEncoding(), broker, repo.get(), detail);
                    } else {
                        response.sendError(HttpServletResponse.SC_NOT_ACCEPTABLE, "Unsupported Accept header: " + accept);
                    }
                } else {
                    // whatever name is in the address
                    final String abbrev = path.substring(1);
                    final Optional<Package> pkg = getPackageByAbbrev(abbrev, repo);
                    if (!pkg.isPresent()) {
                        response.sendError(HttpServletResponse.SC_NOT_FOUND, "Package not found: " + abbrev);
                    } else if (accept != null && accept.startsWith(MediaType.APPLICATION_XML)) {
                        writePackageMetadataXml(response, getContainerEncoding(), broker, pkg.get(), detail);
                    } else if (accept != null && accept.startsWith(MediaType.APPLICATION_JSON)) {
                        writePackageMetadataJson(response, getContainerEncoding(), broker, pkg.get(), detail);
                    } else {
                        response.sendError(HttpServletResponse.SC_NOT_ACCEPTABLE, "Unsupported Accept header: " + accept);
                    }
                }
            } else {
                throw new ServletException("EXPath repository not available");
            }

            transaction.commit();

        } catch (final EXistException e) {
            if (response.isCommitted()) {
                throw new ServletException(e.getMessage(), e);
            }
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
        } catch (final Throwable e) {
            getLog().error(e.getMessage(), e);
            throw new ServletException("An error occurred: " + e.getMessage(), e);
        }
    }

    protected void writePackageListXml(final HttpServletResponse response, final String encoding, final DBBroker broker,
                                       final ExistRepository repo, final String detail) throws IOException, PackageException, XPathException {

        response.setContentType(MediaType.APPLICATION_XML + "; charset=" + encoding);

        @Nullable SAXSerializer serializer = null;

        try (final Writer writer = new OutputStreamWriter(response.getOutputStream(), encoding)) {
            serializer = (SAXSerializer) SerializerPool.getInstance().borrowObject(SAXSerializer.class);

            serializer.setOutput(writer, DEFAULT_PROPERTIES);

            serializer.startDocument();
            final AttributesImpl attrs = new AttributesImpl();
            attrs.addAttribute(XMLConstants.NULL_NS_URI, SPEC_ATTR, SPEC_ATTR, "CDATA", "1.0.0");

            serializer.startElement(PKG_API_NS, PACKAGE_LIST_ELEMENT, PACKAGE_LIST_ELEMENT, attrs);

            for (final Packages pkgs : repo.getParentRepo().listPackages()) {
                writePackageXml(serializer, broker, pkgs.latest(), detail);
            }

            serializer.endElement(PKG_API_NS, PACKAGE_LIST_ELEMENT, PACKAGE_LIST_ELEMENT);

            serializer.endDocument();

        } catch (final SAXException e) {
            // should never happen
            LOG.warn("Error while serializing package list: {}", e.getMessage(), e);
        } finally {
            if (serializer != null) {
                SerializerPool.getInstance().returnObject(serializer);
            }
        }
    }

    private void writePackageXml(final SAXSerializer serializer, final DBBroker broker, final Package pkg,
                                 final String detail) throws SAXException, PackageException, XPathException {
        final AttributesImpl attrs = new AttributesImpl();
        attrs.addAttribute(XMLConstants.NULL_NS_URI, NAME_ATTR, NAME_ATTR, "CDATA", pkg.getName());
        attrs.addAttribute(XMLConstants.NULL_NS_URI, ABBREV_ATTR, ABBREV_ATTR, "CDATA", pkg.getAbbrev());
        attrs.addAttribute(XMLConstants.NULL_NS_URI, VERSION_ATTR, VERSION_ATTR, "CDATA", pkg.getVersion());
        attrs.addAttribute(XMLConstants.NULL_NS_URI, SPEC_ATTR, SPEC_ATTR, "CDATA", PKG_SPEC_VERSION);
        serializer.startElement(PKG_NS, PACKAGE_ELEMENT, PACKAGE_ELEMENT, attrs);

        if (DETAIL_MEDIUM.equals(detail) || DETAIL_FULL.equals(detail)) {
            final DocumentImpl descriptor = getPackageDescriptor(broker, getPackageDir(pkg));
            if (descriptor != null) {

                final Optional<ElementImpl> title = findElement(descriptor, TITLE_ELEMENT);
                if (title.isPresent()) {
                    attrs.clear();
                    serializer.startElement(PKG_NS, TITLE_ELEMENT.getLocalPart(), TITLE_ELEMENT.getLocalPart(), attrs);
                    final String titleStr = title.get().getStringValue();
                    serializer.characters(titleStr.toCharArray(), 0, titleStr.length());
                    serializer.endElement(PKG_NS, TITLE_ELEMENT.getLocalPart(), TITLE_ELEMENT.getLocalPart());
                }

                if (DETAIL_FULL.equals(detail)) {
                    final InMemoryNodeSet deps = findElements(descriptor, DEPENDENCY_ELEMENT);
                    for (final SequenceIterator i = deps.iterate(); i.hasNext(); ) {
                        final Element dependency = (Element) i.nextItem();
                        attrs.clear();

                        @Nullable final String pkgName = nullIfEmpty(dependency.getAttribute(PACKAGE_ATTR));
                        if (pkgName != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, PACKAGE_ATTR, PACKAGE_ATTR, "CDATA", pkgName);
                        }
                        @Nullable final String processor = nullIfEmpty(dependency.getAttribute(PROCESSOR_ATTR));
                        if (processor != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, PROCESSOR_ATTR, PROCESSOR_ATTR, "CDATA", processor);
                        }
                        @Nullable final String versionStr = nullIfEmpty(dependency.getAttribute(VERSION_ATTR));
                        if (versionStr != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, VERSION_ATTR, VERSION_ATTR, "CDATA", versionStr);
                        }
                        @Nullable final String versions = nullIfEmpty(dependency.getAttribute(VERSIONS_ATTR));
                        if (versions != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, VERSIONS_ATTR, VERSIONS_ATTR, "CDATA", versions);
                        }
                        @Nullable final String semVer = nullIfEmpty(dependency.getAttribute(SEMVER_ATTR));
                        if (semVer != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, SEMVER_ATTR, SEMVER_ATTR, "CDATA", semVer);
                        }
                        @Nullable final String semVerMin = nullIfEmpty(dependency.getAttribute(SEMVER_MIN_ATTR));
                        if (semVerMin != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, SEMVER_MIN_ATTR, SEMVER_MIN_ATTR, "CDATA", semVerMin);
                        }
                        @Nullable final String semVerMax = nullIfEmpty(dependency.getAttribute(SEMVER_MAX_ATTR));
                        if (semVerMax != null) {
                            attrs.addAttribute(XMLConstants.NULL_NS_URI, SEMVER_MAX_ATTR, SEMVER_MAX_ATTR, "CDATA", semVerMax);
                        }

                        serializer.startElement(PKG_NS, DEPENDENCY_ELEMENT.getLocalPart(), DEPENDENCY_ELEMENT.getLocalPart(), attrs);
                        serializer.endElement(PKG_NS, DEPENDENCY_ELEMENT.getLocalPart(), DEPENDENCY_ELEMENT.getLocalPart());
                    }
                }
            }
        }
        serializer.endElement(PKG_NS, PACKAGE_ELEMENT, PACKAGE_ELEMENT);
    }


    protected void writePackageMetadataXml(final HttpServletResponse response, final String encoding, final DBBroker broker,
                                           final Package pkg, final String detail) throws IOException, PackageException, XPathException {

        response.setContentType(MediaType.APPLICATION_XML + "; charset=" + encoding);

        @Nullable SAXSerializer serializer = null;

        try (final Writer writer = new OutputStreamWriter(response.getOutputStream(), encoding)) {
            serializer = (SAXSerializer) SerializerPool.getInstance().borrowObject(SAXSerializer.class);

            serializer.setOutput(writer, DEFAULT_PROPERTIES);

            serializer.startDocument();
            writePackageXml(serializer, broker, pkg, detail);
            serializer.endDocument();

        } catch (final SAXException e) {
            // should never happen
            LOG.warn("Error while serializing package metadata: {}", e.getMessage(), e);
        } finally {
            if (serializer != null) {
                SerializerPool.getInstance().returnObject(serializer);
            }
        }
    }


    protected void writePackageListJson(final HttpServletResponse response, final String encoding, final DBBroker broker,
                                        final ExistRepository repo, final String detail) throws IOException, PackageException, XPathException {

        response.setContentType(MediaType.APPLICATION_JSON + "; charset=" + encoding);

        final JSONObject root = new JSONObject();
        root.addObject(new JSONSimpleProperty(SPEC_ATTR, "1.0.0"));

        for (final Packages pkgs : repo.getParentRepo().listPackages()) {
            final JSONObject jsonPackage = new JSONObject(PACKAGES_PROPERTY);
            jsonPackage.setSerializationType(JSONNode.SerializationType.AS_ARRAY);
            addPackageJson(jsonPackage, broker, pkgs.latest(), detail);
            root.addObject(jsonPackage);
        }

        try (final Writer writer = new OutputStreamWriter(response.getOutputStream(), encoding)) {
            root.serialize(writer, true);
        }
    }

    private void addPackageJson(final JSONObject jsonPackage, final DBBroker broker, final Package pkg,
                                final String detail) throws PackageException, XPathException {
        jsonPackage.addObject(new JSONSimpleProperty(NAME_ATTR, pkg.getName()));
        jsonPackage.addObject(new JSONSimpleProperty(ABBREV_ATTR, pkg.getAbbrev()));
        jsonPackage.addObject(new JSONSimpleProperty(VERSION_ATTR, pkg.getVersion()));
        jsonPackage.addObject(new JSONSimpleProperty(SPEC_ATTR, PKG_SPEC_VERSION));

        if (DETAIL_MEDIUM.equals(detail) || DETAIL_FULL.equals(detail)) {
            final DocumentImpl descriptor = getPackageDescriptor(broker, getPackageDir(pkg));
            if (descriptor != null) {

                final Optional<ElementImpl> title = findElement(descriptor, TITLE_ELEMENT);
                if (title.isPresent()) {
                    jsonPackage.addObject(new JSONSimpleProperty(TITLE_ELEMENT.getLocalPart(), title.get().getStringValue()));
                }

                if (DETAIL_FULL.equals(detail)) {
                    final InMemoryNodeSet deps = findElements(descriptor, DEPENDENCY_ELEMENT);
                    for (final SequenceIterator i = deps.iterate(); i.hasNext(); ) {
                        final Element dependency = (Element) i.nextItem();
                        final JSONObject jsonDependency = new JSONObject(DEPENDENCY_ELEMENT.getLocalPart());
                        jsonDependency.setSerializationType(JSONNode.SerializationType.AS_ARRAY);

                        @Nullable final String pkgName = nullIfEmpty(dependency.getAttribute(PACKAGE_ATTR));
                        if (pkgName != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(PACKAGE_ATTR, pkgName));
                        }
                        @Nullable final String processor = nullIfEmpty(dependency.getAttribute(PROCESSOR_ATTR));
                        if (processor != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(PROCESSOR_ATTR, processor));
                        }
                        @Nullable final String versionStr = nullIfEmpty(dependency.getAttribute(VERSION_ATTR));
                        if (versionStr != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(VERSION_ATTR, versionStr));
                        }
                        @Nullable final String versions = nullIfEmpty(dependency.getAttribute(VERSIONS_ATTR));
                        if (versions != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(VERSIONS_ATTR, versions));
                        }
                        @Nullable final String semVer = nullIfEmpty(dependency.getAttribute(SEMVER_ATTR));
                        if (semVer != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(SEMVER_ATTR, semVer));
                        }
                        @Nullable final String semVerMin = nullIfEmpty(dependency.getAttribute(SEMVER_MIN_ATTR));
                        if (semVerMin != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(SEMVER_MIN_ATTR, semVerMin));
                        }
                        @Nullable final String semVerMax = nullIfEmpty(dependency.getAttribute(SEMVER_MAX_ATTR));
                        if (semVerMax != null) {
                            jsonDependency.addObject(new JSONSimpleProperty(SEMVER_MAX_ATTR, semVerMax));
                        }

                        jsonPackage.addObject(jsonDependency);
                    }
                }
            }
        }
    }


    protected void writePackageMetadataJson(final HttpServletResponse response, final String encoding, final DBBroker broker,
                                            final Package pkg, final String detail) throws IOException, PackageException, XPathException {

        response.setContentType(MediaType.APPLICATION_JSON + "; charset=" + encoding);

        final JSONObject root = new JSONObject();
        addPackageJson(root, broker, pkg, detail);

        try (final Writer writer = new OutputStreamWriter(response.getOutputStream(), encoding)) {
            root.serialize(writer, true);
        }
    }

    protected Path getPackageDir(final Package pkg) {
        final FileSystemStorage.FileSystemResolver resolver = (FileSystemStorage.FileSystemResolver) pkg.getResolver();
        return resolver.resolveResourceAsFile("");
    }

    protected DocumentImpl getPackageDescriptor(final DBBroker broker, final Path packageDir) throws PackageException {
        // find and parse the expath-pkg.xml descriptor
        final Path descriptorFile = packageDir.resolve("expath-pkg.xml");
        if (!Files.isReadable(descriptorFile)) {
            return null;
        }
        try (final InputStream is = new BufferedInputStream(Files.newInputStream(descriptorFile))) {
            return DocUtils.parse(broker.getBrokerPool(), null, is, null);
        } catch (final XPathException | IOException e) {
            throw new PackageException("Failed to parse expath-pkg.xml: " + e.getMessage(), e);
        }
    }

    private Optional<ElementImpl> findElement(final NodeImpl root, final QName qname) throws XPathException {
        final InMemoryNodeSet setupNodes = new InMemoryNodeSet();
        root.selectDescendants(false, new NameTest(Type.ELEMENT, qname), setupNodes);
        if (setupNodes.getItemCount() == 0) {
            return Optional.empty();
        }
        return Optional.of((ElementImpl) setupNodes.itemAt(0));
    }

    private InMemoryNodeSet findElements(final NodeImpl root, final QName qname) throws XPathException {
        final InMemoryNodeSet setupNodes = new InMemoryNodeSet();
        root.selectDescendants(false, new NameTest(Type.ELEMENT, qname), setupNodes);
        return setupNodes;
    }

    protected Optional<Package> getPackageByAbbrev(final String abbrev, final Optional<ExistRepository> repo) throws PackageException {
        if (repo.isPresent()) {
            for (final Packages pp : repo.get().getParentRepo().listPackages()) {
                final Package pkg = pp.latest();
                if (pkg.getAbbrev().equals(abbrev)) {
                    return Optional.ofNullable(pkg);
                }
            }
        }
        return Optional.empty();
    }


    @Override
    protected void doHead(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {

        // authenticate the user
        final Subject user = authenticate(request, response);
        if (user == null) {
            // You now get a HTTP Authentication challenge if there is no user
            return;
        }
        // process the request and a connection for this user
        try (final DBBroker broker = getPool().get(Optional.of(user));
             final Txn transaction = getPool().getTransactionManager().beginTransaction()) {

            final Optional<ExistRepository> repo = broker.getBrokerPool().getExpathRepo();

            if (repo.isPresent()) {
                final String path = request.getPathInfo();
                if (path == null || path.isEmpty() || "/".equals(path)) {

                    response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED, "HEAD is only supported for a package");
                } else {

                    final String abbrev = path.substring(1);
                    final Optional<Package> pkg = getPackageByAbbrev(abbrev, repo);
                    if (!pkg.isPresent()) {
                        response.sendError(HttpServletResponse.SC_NOT_FOUND, "Package not found: " + abbrev);
                    } else {
                        response.setStatus(HttpServletResponse.SC_OK);
                    }
                }
            } else {
                throw new ServletException("EXPath repository not available");
            }

            transaction.commit();

        } catch (final EXistException e) {
            if (response.isCommitted()) {
                throw new ServletException(e.getMessage(), e);
            }
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
        } catch (final Throwable e) {
            getLog().error(e.getMessage(), e);
            throw new ServletException("An error occurred: " + e.getMessage(), e);
        }
    }


    @Override
    protected void doDelete(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {

        // authenticate the user
        final Subject user = authenticate(request, response);
        if (user == null) {
            // You now get a HTTP Authentication challenge if there is no user
            return;
        }


        if (!user.hasDbaRole()) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "You need to be a member of the dba group to uninstall a package");
            return;
        }

        // process the request and a connection for this user
        try (final DBBroker broker = getPool().get(Optional.of(user));
             final Txn transaction = getPool().getTransactionManager().beginTransaction()) {

            final Optional<ExistRepository> repo = broker.getBrokerPool().getExpathRepo();

            if (repo.isPresent()) {
                final String path = request.getPathInfo();
                if (path == null || path.isEmpty() || "/".equals(path)) {
                    response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED, "DELETE is only supported for a package");
                } else {
                    final String abbrev = path.substring(1);
                    final Optional<Package> pkg = getPackageByAbbrev(abbrev, repo);
                    if (!pkg.isPresent()) {
                        response.sendError(HttpServletResponse.SC_NOT_FOUND, "Package not found: " + abbrev);
                    } else {
                        final String pkgName = pkg.get().getName();

                        final Deployment deployment = new Deployment();
                        deployment.undeploy(broker, transaction, pkgName, repo);

                        repo.get().getParentRepo().removePackage(pkgName, false, new BatchUserInteraction());
                        repo.get().reportAction(ExistRepository.Action.UNINSTALL, pkgName);
                        broker.getBrokerPool().getXQueryPool().clear();

                        response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                    }
                }
            } else {
                throw new ServletException("EXPath repository not available");
            }

            transaction.commit();

        } catch (final EXistException e) {
            if (response.isCommitted()) {
                throw new ServletException(e.getMessage(), e);
            }
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
        } catch (final Throwable e) {
            getLog().error(e.getMessage(), e);
            throw new ServletException("An error occurred: " + e.getMessage(), e);
        }
    }


    @Override
    protected void doPost(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {

        // authenticate the user
        final Subject user = authenticate(request, response);
        if (user == null) {
            // You now get a HTTP Authentication challenge if there is no user
            return;
        }

        if (!user.hasDbaRole()) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "You need to be a member of the dba group to install a package");
            return;
        }

        try (final DBBroker broker = getPool().get(Optional.of(user));
             final Txn transaction = getPool().getTransactionManager().beginTransaction()) {

            final Optional<ExistRepository> repo = broker.getBrokerPool().getExpathRepo();

            if (repo.isPresent()) {
                final String path = request.getPathInfo();
                if (!(path == null || path.isEmpty() || "/".equals(path))) {
                    response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED, "POST is only supported for the package list");
                } else {
                    final TemporaryFileManager temporaryFileManager = TemporaryFileManager.getInstance();
                    final Path xarFile = temporaryFileManager.getTemporaryFile();
                    try {
                        try (final InputStream is = request.getInputStream();
                             final OutputStream os = Files.newOutputStream(xarFile)) {
                            InputStreamUtil.copy(is, os);
                        }
                        final XarSource xar = new XarFileSource(xarFile);
                        final Deployment deployment = new Deployment();

                        final Optional<String> pkgName = deployment.getNameFromDescriptor(broker, xar);
                        if (!pkgName.isPresent()) {
                            throw new PackageException("Missing descriptor from package");
                        }
                        @Nullable final Packages existing = repo.get().getParentRepo().getPackages(pkgName.get());
                        @Nullable final String existingVersion = existing != null ? existing.latest().getVersion() : null;


                        deployment.installAndDeploy(broker, transaction, xar, null);


                        final Package installed = repo.get().getParentRepo().getPackages(pkgName.get()).latest();
                        response.setHeader(LOCATION_HEADER, request.getRequestURL() + "/" + installed.getAbbrev());
                        if (existing == null) {
                            response.setStatus(HttpServletResponse.SC_CREATED);
                        } else {
                            final boolean replaced = !installed.getVersion().equals(existingVersion);
                            response.setHeader(REPLACED_PACKAGE_HEADER, Boolean.toString(replaced));
                            response.setStatus(HttpServletResponse.SC_OK);
                        }
                    } finally {
                        temporaryFileManager.returnTemporaryFile(xarFile);
                    }
                }
            } else {
                throw new ServletException("EXPath repository not available");
            }

            transaction.commit();

        } catch (final EXistException e) {
            if (response.isCommitted()) {
                throw new ServletException(e.getMessage(), e);
            }
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
        } catch (final Throwable e) {
            getLog().error(e.getMessage(), e);
            throw new ServletException("An error occurred: " + e.getMessage(), e);
        }
    }

}
