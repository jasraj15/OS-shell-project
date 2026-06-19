import java.util.Scanner;
import java.io.File;

public class Main {

    static File currentDirectory = new File(System.getProperty("user.dir"));

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();

            if (input.equals("exit")) {
                break;

            } else if (input.startsWith("cd ")) {

                String directory = input.substring(3);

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

            } else if (input.equals("pwd")) {

                System.out.println(currentDirectory.getAbsolutePath());

            } else if (input.startsWith("echo ")) {

                System.out.println(input.substring(5));

            } else if (input.startsWith("type ")) {

                String command = input.substring(5);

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

                String[] parts = input.split(" ");
                String command = parts[0];

                String path = System.getenv("PATH");
                String[] directories = path.split(File.pathSeparator);

                File executable = null;

                for (String dirPath : directories) {

                    File file = new File(dirPath, command);

                    if (file.exists() && file.canExecute()) {
                        executable = file;
                        break;
                    }
                }

                if (executable != null) {

                    String[] commandToRun = new String[parts.length];
                    commandToRun[0] = command;

                    for (int i = 1; i < parts.length; i++) {
                        commandToRun[i] = parts[i];
                    }

                    Process process = Runtime.getRuntime().exec(
                            commandToRun,
                            null,
                            currentDirectory);

                    process.getInputStream().transferTo(System.out);
                    process.getErrorStream().transferTo(System.err);

                    process.waitFor();

                } else {

                    System.out.println(command + ": command not found");
                }
            }
        }
    }
}