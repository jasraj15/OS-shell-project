import java.util.Scanner;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class Main {

    static File currentDirectory = new File(System.getProperty("user.dir"));

    public static List<String> parseCommand(String input) {
        List<String> parts = new ArrayList<>();

        StringBuilder current = new StringBuilder();

        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            // Single quotes
            if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                continue;
            }

            // Double quotes
            if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                continue;
            }

            // Backslashes inside double quotes
            if (inDoubleQuotes && c == '\\') {

                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);

                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;
                        continue;
                    } else {
                        current.append('\\');
                        continue;
                    }
                }
            }

            // Backslashes outside quotes
            if (!inSingleQuotes && !inDoubleQuotes && c == '\\') {

                if (i + 1 < input.length()) {
                    current.append(input.charAt(i + 1));
                    i++;
                    continue;
                }
            }

            // Argument separator
            if (Character.isWhitespace(c)
                    && !inSingleQuotes
                    && !inDoubleQuotes) {

                if (current.length() > 0) {
                    parts.add(current.toString());
                    current.setLength(0);
                }

            } else {
                current.append(c);
            }
        }

        if (current.length() > 0) {
            parts.add(current.toString());
        }

        return parts;
    }

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();

            List<String> parsed = parseCommand(input);

            if (parsed.isEmpty()) {
                continue;
            }

            String commandName = parsed.get(0);

            if (commandName.equals("exit")) {
                break;

            } else if (commandName.equals("cd")) {

                if (parsed.size() < 2) {
                    continue;
                }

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
                    System.out.println("cd: " + directory + ": No such file or directory");
                }

            } else if (commandName.equals("pwd")) {

                System.out.println(currentDirectory.getAbsolutePath());

            } else if (commandName.equals("echo")) {

                for (int i = 1; i < parsed.size(); i++) {
                    if (i > 1) {
                        System.out.print(" ");
                    }
                    System.out.print(parsed.get(i));
                }
                System.out.println();

            } else if (commandName.equals("type")) {

                if (parsed.size() < 2) {
                    continue;
                }

                String command = parsed.get(1);

                if (command.equals("echo")
                        || command.equals("exit")
                        || command.equals("type")
                        || command.equals("pwd")
                        || command.equals("cd")) {

                    System.out.println(command + " is a shell builtin");

                } else {

                    String path = System.getenv("PATH");
                    String[] directories = path.split(File.pathSeparator);

                    boolean found = false;

                    for (String dirPath : directories) {

                        File file = new File(dirPath, command);

                        if (file.exists() && file.canExecute()) {
                            System.out.println(command + " is " + file.getAbsolutePath());
                            found = true;
                            break;
                        }
                    }

                    if (!found) {
                        System.out.println(command + ": not found");
                    }
                }

            } else {

                String path = System.getenv("PATH");
                String[] directories = path.split(File.pathSeparator);

                File executable = null;

                for (String dirPath : directories) {

                    File file = new File(dirPath, commandName);

                    if (file.exists() && file.canExecute()) {
                        executable = file;
                        break;
                    }
                }

                if (executable != null) {

                    String[] commandToRun = parsed.toArray(new String[0]);

                    Process process = Runtime.getRuntime().exec(
                            commandToRun,
                            null,
                            currentDirectory);

                    process.getInputStream().transferTo(System.out);
                    process.getErrorStream().transferTo(System.err);

                    process.waitFor();

                } else {

                    System.out.println(commandName + ": command not found");
                }
            }
        }
    }
}