import java.util.Scanner;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

public class Main {

    static File currentDirectory = new File(System.getProperty("user.dir"));

    static class Job {
        int id;
        long pid;
        String command;
        Process process;

        Job(int id, long pid, String command, Process process) {
            this.id = id; this.pid = pid; this.command = command; this.process = process;
        }

        boolean isRunning() { return process.isAlive(); }
    }

    static List<Job> jobList = new ArrayList<>();

    static class ParsedCommand {
        List<String> args;
        String stdoutFile;
        boolean stdoutAppend;
        String stderrFile;
        boolean stderrAppend;

        ParsedCommand(List<String> args,
                      String stdoutFile, boolean stdoutAppend,
                      String stderrFile, boolean stderrAppend) {
            this.args = args;
            this.stdoutFile = stdoutFile;
            this.stdoutAppend = stdoutAppend;
            this.stderrFile = stderrFile;
            this.stderrAppend = stderrAppend;
        }
    }

    public static List<String> parseCommand(String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\'' && !inDoubleQuotes) { inSingleQuotes = !inSingleQuotes; continue; }
            if (c == '"' && !inSingleQuotes)  { inDoubleQuotes = !inDoubleQuotes; continue; }

            if (inDoubleQuotes && c == '\\' && i + 1 < input.length()) {
                char next = input.charAt(i + 1);
                if (next == '"' || next == '\\') { current.append(next); i++; continue; }
                else { current.append('\\'); continue; }
            }

            if (!inSingleQuotes && !inDoubleQuotes && c == '\\' && i + 1 < input.length()) {
                current.append(input.charAt(i + 1)); i++; continue;
            }

            if (Character.isWhitespace(c) && !inSingleQuotes && !inDoubleQuotes) {
                if (current.length() > 0) { parts.add(current.toString()); current.setLength(0); }
            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) parts.add(current.toString());
        return parts;
    }

    public static ParsedCommand extractRedirection(List<String> tokens) {
        List<String> args = new ArrayList<>();
        String stdoutFile = null; boolean stdoutAppend = false;
        String stderrFile = null; boolean stderrAppend = false;

        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);

            if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) {
                stdoutFile = tokens.get(++i); stdoutAppend = false;
            } else if ((t.equals(">>") || t.equals("1>>")) && i + 1 < tokens.size()) {
                stdoutFile = tokens.get(++i); stdoutAppend = true;
            } else if (t.equals("2>") && i + 1 < tokens.size()) {
                stderrFile = tokens.get(++i); stderrAppend = false;
            } else if (t.equals("2>>") && i + 1 < tokens.size()) {
                stderrFile = tokens.get(++i); stderrAppend = true;
            } else {
                args.add(t);
            }
        }

        return new ParsedCommand(args, stdoutFile, stdoutAppend, stderrFile, stderrAppend);
    }

    /** Split a token list on bare "|" tokens into pipeline segments. */
    static List<List<String>> splitOnPipe(List<String> tokens) {
        List<List<String>> segments = new ArrayList<>();
        List<String> current = new ArrayList<>();
        for (String t : tokens) {
            if (t.equals("|")) {
                segments.add(current);
                current = new ArrayList<>();
            } else {
                current.add(t);
            }
        }
        segments.add(current);
        return segments;
    }

    /** Find an executable on PATH, or null. */
    static File findExecutable(String name) {
        for (String dir : System.getenv("PATH").split(File.pathSeparator)) {
            File f = new File(dir, name);
            if (f.exists() && f.canExecute()) return f;
        }
        return null;
    }

    /** Checks all background jobs, prints Done for finished ones, removes them. */
    static void reapJobs(PrintStream out) {
        boolean[] alive = new boolean[jobList.size()];
        for (int i = 0; i < jobList.size(); i++) alive[i] = jobList.get(i).isRunning();

        int last = jobList.size() - 1;
        for (int i = 0; i < jobList.size(); i++) {
            if (!alive[i]) {
                String marker = (i == last) ? "+" : (i == last - 1) ? "-" : " ";
                out.printf("[%d]%s  %-24s%s%n", jobList.get(i).id, marker, "Done", jobList.get(i).command);
            }
        }
        for (int i = alive.length - 1; i >= 0; i--) {
            if (!alive[i]) jobList.remove(i);
        }
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            reapJobs(System.out);
            System.out.print("$ ");
            String input = scanner.nextLine();

            List<String> tokens = parseCommand(input);
            if (tokens.isEmpty()) continue;

            // Check for background operator
            boolean background = false;
            if (!tokens.isEmpty() && tokens.get(tokens.size() - 1).equals("&")) {
                background = true;
                tokens = new ArrayList<>(tokens);
                tokens.remove(tokens.size() - 1);
            }

            // ── Pipeline handling ──────────────────────────────────────────────
            List<List<String>> segments = splitOnPipe(tokens);
            if (segments.size() > 1) {
                // Build a chain: each process's stdout feeds the next's stdin
                int n = segments.size();
                Process[] procs = new Process[n];
                Process prevProc = null;

                for (int s = 0; s < n; s++) {
                    ParsedCommand seg = extractRedirection(segments.get(s));
                    if (seg.args.isEmpty()) continue;

                    ProcessBuilder pb = new ProcessBuilder(seg.args.toArray(new String[0]));
                    pb.directory(currentDirectory);

                    // stdin: read from previous process's stdout pipe
                    if (prevProc != null) {
                        pb.redirectInput(ProcessBuilder.Redirect.PIPE);
                    } else {
                        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                    }

                    // stdout: pipe to next stage, or inherit terminal for last stage
                    if (s < n - 1) {
                        pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                    } else {
                        // Last segment: honour file redirection or inherit
                        if (seg.stdoutFile != null && !seg.stdoutAppend) {
                            pb.redirectOutput(new File(seg.stdoutFile));
                        } else if (seg.stdoutFile != null && seg.stdoutAppend) {
                            pb.redirectOutput(ProcessBuilder.Redirect.PIPE); // handled below
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }
                    }
                    pb.redirectError(ProcessBuilder.Redirect.INHERIT);

                    Process proc = pb.start();
                    procs[s] = proc;

                    // Wire previous stdout → this stdin via a thread
                    if (prevProc != null) {
                        final Process src = prevProc;
                        final Process dst = proc;
                        Thread pipe = new Thread(() -> {
                            try {
                                src.getInputStream().transferTo(dst.getOutputStream());
                                dst.getOutputStream().close();
                            } catch (Exception ignored) {}
                        });
                        pipe.setDaemon(true);
                        pipe.start();
                    }

                    // Handle append mode for last segment
                    if (s == n - 1 && seg.stdoutFile != null && seg.stdoutAppend) {
                        final Process lastProc = proc;
                        final String outFile = seg.stdoutFile;
                        Thread t = new Thread(() -> {
                            try (FileOutputStream fos = new FileOutputStream(outFile, true)) {
                                lastProc.getInputStream().transferTo(fos);
                            } catch (Exception ignored) {}
                        });
                        t.setDaemon(true);
                        t.start();
                    }

                    prevProc = proc;
                }

                // Wait for all processes to finish
                for (Process p : procs) {
                    if (p != null) p.waitFor();
                }
                continue;
            }
            // ── End pipeline handling ──────────────────────────────────────────

            ParsedCommand cmd = extractRedirection(tokens);
            List<String> parsed = cmd.args;
            if (parsed.isEmpty()) continue;

            String commandName = parsed.get(0);

            FileOutputStream stdoutFos = null;
            FileOutputStream stderrFos = null;
            PrintStream outStream = System.out;
            PrintStream errStream = System.err;

            if (cmd.stdoutFile != null) {
                stdoutFos = new FileOutputStream(cmd.stdoutFile, cmd.stdoutAppend);
                outStream = new PrintStream(stdoutFos);
            }
            if (cmd.stderrFile != null) {
                stderrFos = new FileOutputStream(cmd.stderrFile, cmd.stderrAppend);
                errStream = new PrintStream(stderrFos);
            }

            try {
                if (commandName.equals("exit")) {
                    break;

                } else if (commandName.equals("cd")) {
                    if (parsed.size() < 2) continue;
                    String directory = parsed.get(1);
                    File targetDirectory;
                    if (directory.equals("~")) {
                        targetDirectory = new File(System.getenv("HOME"));
                    } else if (directory.startsWith("/")) {
                        targetDirectory = new File(directory);
                    } else {
                        targetDirectory = new File(currentDirectory, directory);
                    }
                    targetDirectory = targetDirectory.getCanonicalFile();
                    if (targetDirectory.exists() && targetDirectory.isDirectory()) {
                        currentDirectory = targetDirectory;
                    } else {
                        errStream.println("cd: " + directory + ": No such file or directory");
                    }

                } else if (commandName.equals("pwd")) {
                    outStream.println(currentDirectory.getAbsolutePath());

                } else if (commandName.equals("echo")) {
                    for (int i = 1; i < parsed.size(); i++) {
                        if (i > 1) outStream.print(" ");
                        outStream.print(parsed.get(i));
                    }
                    outStream.println();

                } else if (commandName.equals("type")) {
                    if (parsed.size() < 2) continue;
                    String command = parsed.get(1);
                    if (command.equals("echo") || command.equals("exit")
                            || command.equals("type") || command.equals("pwd")
                            || command.equals("cd") || command.equals("jobs")) {
                        outStream.println(command + " is a shell builtin");
                    } else {
                        boolean found = false;
                        for (String dirPath : System.getenv("PATH").split(File.pathSeparator)) {
                            File file = new File(dirPath, command);
                            if (file.exists() && file.canExecute()) {
                                outStream.println(command + " is " + file.getAbsolutePath());
                                found = true; break;
                            }
                        }
                        if (!found) errStream.println(command + ": not found");
                    }

                } else if (commandName.equals("jobs")) {
                    boolean[] alive = new boolean[jobList.size()];
                    for (int i = 0; i < jobList.size(); i++) alive[i] = jobList.get(i).isRunning();

                    int last = jobList.size() - 1;
                    for (int i = 0; i < jobList.size(); i++) {
                        Job job = jobList.get(i);
                        String marker = (i == last) ? "+" : (i == last - 1) ? "-" : " ";
                        if (alive[i]) {
                            outStream.printf("[%d]%s  %-24s%s &%n", job.id, marker, "Running", job.command);
                        } else {
                            outStream.printf("[%d]%s  %-24s%s%n", job.id, marker, "Done", job.command);
                        }
                    }
                    for (int i = alive.length - 1; i >= 0; i--) {
                        if (!alive[i]) jobList.remove(i);
                    }

                } else {
                    File executable = findExecutable(commandName);

                    if (executable != null) {
                        ProcessBuilder pb = new ProcessBuilder(parsed.toArray(new String[0]));
                        pb.directory(currentDirectory);

                        if (cmd.stdoutFile != null) {
                            pb.redirectOutput(new File(cmd.stdoutFile));
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }
                        if (cmd.stderrFile != null) {
                            pb.redirectError(new File(cmd.stderrFile));
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        boolean needPipeOut = cmd.stdoutFile != null && cmd.stdoutAppend;
                        boolean needPipeErr = cmd.stderrFile != null && cmd.stderrAppend;
                        if (needPipeOut) pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                        if (needPipeErr) pb.redirectError(ProcessBuilder.Redirect.PIPE);

                        Process process = pb.start();

                        if (background) {
                            int jobId = jobList.isEmpty() ? 1
                                    : jobList.stream().mapToInt(j -> j.id).max().getAsInt() + 1;
                            System.out.println("[" + jobId + "] " + process.pid());
                            String cmdString = String.join(" ", parsed);
                            jobList.add(new Job(jobId, process.pid(), cmdString, process));
                        } else {
                            if (needPipeOut || needPipeErr) {
                                final PrintStream finalOut = outStream;
                                final PrintStream finalErr = errStream;
                                Thread t1 = needPipeOut ? new Thread(() -> {
                                    try { byte[] b = process.getInputStream().readAllBytes(); finalOut.write(b); finalOut.flush(); } catch (Exception ignored) {}
                                }) : null;
                                Thread t2 = needPipeErr ? new Thread(() -> {
                                    try { byte[] b = process.getErrorStream().readAllBytes(); finalErr.write(b); finalErr.flush(); } catch (Exception ignored) {}
                                }) : null;
                                if (t1 != null) t1.start();
                                if (t2 != null) t2.start();
                                if (t1 != null) t1.join();
                                if (t2 != null) t2.join();
                            }
                            process.waitFor();
                        }

                    } else {
                        errStream.println(commandName + ": command not found");
                    }
                }

            } finally {
                if (stdoutFos != null) { outStream.flush(); outStream.close(); stdoutFos.close(); }
                if (stderrFos != null) { errStream.flush(); errStream.close(); stderrFos.close(); }
            }
        }
    }
}

public class Main {

    static File currentDirectory = new File(System.getProperty("user.dir"));

    static class Job {
        int id;
        long pid;
        String command;
        Process process;

        Job(int id, long pid, String command, Process process) {
            this.id = id; this.pid = pid; this.command = command; this.process = process;
        }

        boolean isRunning() { return process.isAlive(); }
    }

    static List<Job> jobList = new ArrayList<>();

    static class ParsedCommand {
        List<String> args;
        String stdoutFile;
        boolean stdoutAppend;  // true = >>, false = >
        String stderrFile;
        boolean stderrAppend;  // true = 2>>, false = 2>

        ParsedCommand(List<String> args,
                      String stdoutFile, boolean stdoutAppend,
                      String stderrFile, boolean stderrAppend) {
            this.args = args;
            this.stdoutFile = stdoutFile;
            this.stdoutAppend = stdoutAppend;
            this.stderrFile = stderrFile;
            this.stderrAppend = stderrAppend;
        }
    }

    public static List<String> parseCommand(String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\'' && !inDoubleQuotes) { inSingleQuotes = !inSingleQuotes; continue; }
            if (c == '"' && !inSingleQuotes)  { inDoubleQuotes = !inDoubleQuotes; continue; }

            if (inDoubleQuotes && c == '\\' && i + 1 < input.length()) {
                char next = input.charAt(i + 1);
                if (next == '"' || next == '\\') { current.append(next); i++; continue; }
                else { current.append('\\'); continue; }
            }

            if (!inSingleQuotes && !inDoubleQuotes && c == '\\' && i + 1 < input.length()) {
                current.append(input.charAt(i + 1)); i++; continue;
            }

            if (Character.isWhitespace(c) && !inSingleQuotes && !inDoubleQuotes) {
                if (current.length() > 0) { parts.add(current.toString()); current.setLength(0); }
            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) parts.add(current.toString());
        return parts;
    }

    public static ParsedCommand extractRedirection(List<String> tokens) {
        List<String> args = new ArrayList<>();
        String stdoutFile = null; boolean stdoutAppend = false;
        String stderrFile = null; boolean stderrAppend = false;

        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);

            if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) {
                stdoutFile = tokens.get(++i); stdoutAppend = false;
            } else if ((t.equals(">>") || t.equals("1>>")) && i + 1 < tokens.size()) {
                stdoutFile = tokens.get(++i); stdoutAppend = true;
            } else if (t.equals("2>") && i + 1 < tokens.size()) {
                stderrFile = tokens.get(++i); stderrAppend = false;
            } else if (t.equals("2>>") && i + 1 < tokens.size()) {
                stderrFile = tokens.get(++i); stderrAppend = true;
            } else {
                args.add(t);
            }
        }

        return new ParsedCommand(args, stdoutFile, stdoutAppend, stderrFile, stderrAppend);
    }

    /** Checks all background jobs, prints Done for finished ones, removes them. */
    static void reapJobs(PrintStream out) {
        boolean[] alive = new boolean[jobList.size()];
        for (int i = 0; i < jobList.size(); i++) alive[i] = jobList.get(i).isRunning();

        // Compute markers based on full current list
        int last = jobList.size() - 1;
        for (int i = 0; i < jobList.size(); i++) {
            if (!alive[i]) {
                String marker = (i == last) ? "+" : (i == last - 1) ? "-" : " ";
                out.printf("[%d]%s  %-24s%s%n", jobList.get(i).id, marker, "Done", jobList.get(i).command);
            }
        }
        // Remove completed jobs backwards to preserve indices
        for (int i = alive.length - 1; i >= 0; i--) {
            if (!alive[i]) jobList.remove(i);
        }
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            reapJobs(System.out);   // auto-reap before every prompt
            System.out.print("$ ");
            String input = scanner.nextLine();

            List<String> tokens = parseCommand(input);
            if (tokens.isEmpty()) continue;

            // Check for background operator
            boolean background = false;
            if (!tokens.isEmpty() && tokens.get(tokens.size() - 1).equals("&")) {
                background = true;
                tokens = new ArrayList<>(tokens); // make mutable copy
                tokens.remove(tokens.size() - 1);
            }

            ParsedCommand cmd = extractRedirection(tokens);
            List<String> parsed = cmd.args;
            if (parsed.isEmpty()) continue;

            String commandName = parsed.get(0);

            FileOutputStream stdoutFos = null;
            FileOutputStream stderrFos = null;
            PrintStream outStream = System.out;
            PrintStream errStream = System.err;

            if (cmd.stdoutFile != null) {
                stdoutFos = new FileOutputStream(cmd.stdoutFile, cmd.stdoutAppend);
                outStream = new PrintStream(stdoutFos);
            }
            if (cmd.stderrFile != null) {
                stderrFos = new FileOutputStream(cmd.stderrFile, cmd.stderrAppend);
                errStream = new PrintStream(stderrFos);
            }

            try {
                if (commandName.equals("exit")) {
                    break;

                } else if (commandName.equals("cd")) {
                    if (parsed.size() < 2) continue;
                    String directory = parsed.get(1);
                    File targetDirectory;
                    if (directory.equals("~")) {
                        targetDirectory = new File(System.getenv("HOME"));
                    } else if (directory.startsWith("/")) {
                        targetDirectory = new File(directory);
                    } else {
                        targetDirectory = new File(currentDirectory, directory);
                    }
                    targetDirectory = targetDirectory.getCanonicalFile();
                    if (targetDirectory.exists() && targetDirectory.isDirectory()) {
                        currentDirectory = targetDirectory;
                    } else {
                        errStream.println("cd: " + directory + ": No such file or directory");
                    }

                } else if (commandName.equals("pwd")) {
                    outStream.println(currentDirectory.getAbsolutePath());

                } else if (commandName.equals("echo")) {
                    for (int i = 1; i < parsed.size(); i++) {
                        if (i > 1) outStream.print(" ");
                        outStream.print(parsed.get(i));
                    }
                    outStream.println();

                } else if (commandName.equals("type")) {
                    if (parsed.size() < 2) continue;
                    String command = parsed.get(1);
                    if (command.equals("echo") || command.equals("exit")
                            || command.equals("type") || command.equals("pwd")
                            || command.equals("cd") || command.equals("jobs")) {
                        outStream.println(command + " is a shell builtin");
                    } else {
                        String path = System.getenv("PATH");
                        boolean found = false;
                        for (String dirPath : path.split(File.pathSeparator)) {
                            File file = new File(dirPath, command);
                            if (file.exists() && file.canExecute()) {
                                outStream.println(command + " is " + file.getAbsolutePath());
                                found = true; break;
                            }
                        }
                        if (!found) errStream.println(command + ": not found");
                    }

                } else if (commandName.equals("jobs")) {
                    // Snapshot alive state to avoid races
                    boolean[] alive = new boolean[jobList.size()];
                    for (int i = 0; i < jobList.size(); i++) alive[i] = jobList.get(i).isRunning();

                    int last = jobList.size() - 1;
                    for (int i = 0; i < jobList.size(); i++) {
                        Job job = jobList.get(i);
                        String marker = (i == last) ? "+" : (i == last - 1) ? "-" : " ";
                        if (alive[i]) {
                            outStream.printf("[%d]%s  %-24s%s &%n", job.id, marker, "Running", job.command);
                        } else {
                            outStream.printf("[%d]%s  %-24s%s%n", job.id, marker, "Done", job.command);
                        }
                    }
                    // Remove completed jobs after printing
                    for (int i = alive.length - 1; i >= 0; i--) {
                        if (!alive[i]) jobList.remove(i);
                    }

                } else {
                    File executable = null;
                    for (String dirPath : System.getenv("PATH").split(File.pathSeparator)) {
                        File file = new File(dirPath, commandName);
                        if (file.exists() && file.canExecute()) { executable = file; break; }
                    }

                    if (executable != null) {
                        ProcessBuilder pb = new ProcessBuilder(parsed.toArray(new String[0]));
                        pb.directory(currentDirectory);

                        // stdout: redirect to file if specified, otherwise inherit terminal
                        if (cmd.stdoutFile != null) {
                            pb.redirectOutput(new File(cmd.stdoutFile));  // overwrite handled below
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

                        // stderr: redirect to file if specified, otherwise inherit terminal
                        if (cmd.stderrFile != null) {
                            pb.redirectError(new File(cmd.stderrFile));   // overwrite handled below
                        } else {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        // For append mode or fine-grained control, we need PIPE + manual drain.
                        // Re-open with append if needed.
                        boolean needPipeOut = cmd.stdoutFile != null && cmd.stdoutAppend;
                        boolean needPipeErr = cmd.stderrFile != null && cmd.stderrAppend;
                        if (needPipeOut) pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                        if (needPipeErr) pb.redirectError(ProcessBuilder.Redirect.PIPE);

                        Process process = pb.start();

                        if (background) {
                            int jobId = jobList.isEmpty() ? 1
                                    : jobList.stream().mapToInt(j -> j.id).max().getAsInt() + 1;
                            System.out.println("[" + jobId + "] " + process.pid());
                            String cmdString = String.join(" ", parsed);
                            jobList.add(new Job(jobId, process.pid(), cmdString, process));
                            // streams are inherited — nothing to drain; don't waitFor()
                        } else {
                            // If we piped for append-mode, drain to the append FileOutputStream
                            if (needPipeOut || needPipeErr) {
                                final PrintStream finalOut = outStream;
                                final PrintStream finalErr = errStream;
                                Thread t1 = needPipeOut ? new Thread(() -> {
                                    try { byte[] b = process.getInputStream().readAllBytes(); finalOut.write(b); finalOut.flush(); } catch (Exception ignored) {}
                                }) : null;
                                Thread t2 = needPipeErr ? new Thread(() -> {
                                    try { byte[] b = process.getErrorStream().readAllBytes(); finalErr.write(b); finalErr.flush(); } catch (Exception ignored) {}
                                }) : null;
                                if (t1 != null) t1.start();
                                if (t2 != null) t2.start();
                                if (t1 != null) t1.join();
                                if (t2 != null) t2.join();
                            }
                            process.waitFor();
                        }

                    } else {
                        errStream.println(commandName + ": command not found");
                    }
                }

            } finally {
                if (stdoutFos != null) { outStream.flush(); outStream.close(); stdoutFos.close(); }
                if (stderrFos != null) { errStream.flush(); errStream.close(); stderrFos.close(); }
            }
        }
    }
}