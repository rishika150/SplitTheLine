package splittheline.server.demo;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import splittheline.simulator.Run;
import splittheline.simulator.Run.Mode;
import splittheline.simulator.Runs;
import splittheline.simulator.SimulatorException;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.view.ActionView;
import splittheline.simulator.view.ActionsView;
import splittheline.simulator.view.CommandView;
import splittheline.simulator.view.RecordsView;
import splittheline.simulator.view.ReplayView;
import splittheline.simulator.view.RunView;
import splittheline.simulator.view.StepView;

/** The public demonstration over HTTP. Everything it does is done by {@link Runs}. */
@RestController
@Profile("demo")
@RequestMapping(DemoController.PATH)
class DemoController {
    static final String PATH = "/v1/demo/runs";

    private static final Pattern COMMAND_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");
    private static final String OBSERVER = "observer";
    private static final String SERVER = "server";

    private final Runs runs;

    DemoController(Runs runs) {
        this.runs = runs;
    }

    /**
     * @param from null, or what a new sandbox starts from
     * @param commandId null, or an ID with which the request can be repeated if its answer was lost
     */
    record CreateRequest(String mode, Origin from, String commandId) {}

    /** The body is optional. */
    record ResetRequest(String commandId) {}

    record Origin(String run, Integer step) {}

    record CommandRequest(String commandId, Integer expectedStep, ActionView action) {}

    record AdvanceRequest(String commandId, Integer expectedStep) {}

    record Steps(List<StepView> steps) {}

    record OwnRuns(List<RunView> runs) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    RunView create(@RequestBody CreateRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        Mode mode = mode(body.mode());
        requireIdIfAny(body.commandId());
        Origin from = body.from();
        if (from == null) {
            return runs.create(DemoSession.ownerOrNew(request, response), mode, body.commandId());
        }
        if (mode != Mode.SANDBOX || from.run() == null || from.step() == null) {
            throw invalid("only a sandbox can start from a step of another run");
        }
        return runs.branch(
                DemoSession.owner(request), from.run(), from.step(), body.commandId());
    }

    /** So that a page can clear away what it has lost track of. */
    @GetMapping
    OwnRuns list(HttpServletRequest request) {
        return new OwnRuns(runs.of(DemoSession.owner(request)));
    }

    @GetMapping("/{run}")
    RunView describe(@PathVariable String run, HttpServletRequest request) {
        return find(run, request).describe();
    }

    @DeleteMapping("/{run}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void dispose(@PathVariable String run, HttpServletRequest request) {
        runs.dispose(DemoSession.owner(request), run);
    }

    @PostMapping("/{run}/reset")
    @ResponseStatus(HttpStatus.CREATED)
    RunView reset(@PathVariable String run, @RequestBody(required = false) ResetRequest body,
            HttpServletRequest request) {
        String commandId = body == null ? null : body.commandId();
        requireIdIfAny(commandId);
        return runs.reset(DemoSession.owner(request), run, commandId);
    }

    @PostMapping("/{run}/commands")
    CommandView execute(@PathVariable String run, @RequestBody CommandRequest body,
            HttpServletRequest request) {
        requireCommand(body.commandId(), body.expectedStep());
        return find(run, request).execute(body.commandId(), body.expectedStep(), body.action());
    }

    @PostMapping("/{run}/guide/advance")
    CommandView advance(@PathVariable String run, @RequestBody AdvanceRequest body,
            HttpServletRequest request) {
        requireCommand(body.commandId(), body.expectedStep());
        return find(run, request).advance(body.commandId(), body.expectedStep());
    }

    @GetMapping("/{run}/actions")
    ActionsView actions(@PathVariable String run, HttpServletRequest request) {
        return find(run, request).actions();
    }

    @GetMapping("/{run}/steps")
    Steps steps(@PathVariable String run, HttpServletRequest request) {
        return new Steps(find(run, request).steps());
    }

    /**
     * Each perspective has a type of its own, so that none can contain another one's fields.
     *
     * @param since a step of the run. Scanners and the server have no step numbers, so the answer says how
     *     much of what they noticed is newer.
     */
    @GetMapping("/{run}/views/{perspective}")
    Object view(@PathVariable String run, @PathVariable String perspective,
            @RequestParam(required = false) Integer step,
            @RequestParam(defaultValue = "-1") int since, HttpServletRequest request) {
        Run found = find(run, request);
        return switch (perspective) {
            case OBSERVER -> found.observer(step);
            case SERVER -> found.server(step, since);
            default -> found.scanner(perspective, step, since);
        };
    }

    @GetMapping("/{run}/trace")
    Object trace(@PathVariable String run,
            @RequestParam(defaultValue = OBSERVER) String perspective,
            @RequestParam(required = false) Integer step,
            @RequestParam(required = false) Integer after,
            @RequestParam(defaultValue = "-1") int since, HttpServletRequest request) {
        Run found = find(run, request);
        if (perspective.equals(OBSERVER)) {
            return found.observerTrace(step, after == null ? 0 : after);
        }
        if (after != null) {
            throw invalid("only the observer's events can be read in parts");
        }
        return perspective.equals(SERVER)
                ? found.serverTrace(step, since) : found.scannerTrace(perspective, step, since);
    }

    /** The signed records that a perspective has, in readable fields. */
    @GetMapping("/{run}/records")
    RecordsView records(@PathVariable String run,
            @RequestParam(defaultValue = OBSERVER) String perspective,
            @RequestParam(required = false) Integer step, HttpServletRequest request) {
        Run found = find(run, request);
        return switch (perspective) {
            case OBSERVER -> found.observerRecords(step);
            case SERVER -> found.serverRecords(step);
            default -> found.scannerRecords(perspective, step);
        };
    }

    @PostMapping("/{run}/replay")
    ReplayView replay(@PathVariable String run, HttpServletRequest request) {
        return runs.replay(DemoSession.owner(request), run);
    }

    private Run find(String run, HttpServletRequest request) {
        return runs.find(DemoSession.owner(request), run);
    }

    private static Mode mode(String name) {
        for (Mode mode : Mode.values()) {
            if (mode.name().equals(name)) {
                return mode;
            }
        }
        throw invalid("the mode is GUIDED or SANDBOX");
    }

    private static void requireCommand(String commandId, Integer expectedStep) {
        if (commandId == null) {
            throw invalid("a command has an ID");
        }
        requireIdIfAny(commandId);
        if (expectedStep == null) {
            throw invalid("a command names the step it expects");
        }
    }

    private static void requireIdIfAny(String commandId) {
        if (commandId != null && !COMMAND_ID.matcher(commandId).matches()) {
            throw invalid("a command ID has 8 to 64 letters, digits or hyphens");
        }
    }

    private static SimulatorException invalid(String message) {
        return new SimulatorException(Code.INVALID_REQUEST, message);
    }
}
