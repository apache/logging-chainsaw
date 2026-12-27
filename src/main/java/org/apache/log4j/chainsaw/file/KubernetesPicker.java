/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.log4j.chainsaw.file;

import java.awt.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

final class KubernetesPicker extends JPanel {
    final JComboBox<String> contexts = new JComboBox<>();
    final JComboBox<String> namespaces = new JComboBox<>();
    final JComboBox<Kubernetes.Pod> pods = new JComboBox<>();
    final JComboBox<String> containers = new JComboBox<>();
    final JCheckBox labelMode = new JCheckBox("Follow replacements by label");
    final JTextField labelFilter = new JTextField();
    final JButton addToTab = new JButton("Add to tab");
    private final DefaultListModel<Kubernetes.Target> chosen = new DefaultListModel<>();
    private final JList<Kubernetes.Target> feeds = new JList<>(chosen);
    final JButton listPods = new JButton("List pods");
    final JButton open = new JButton("Open logs");
    final JButton save = new JButton("☆ Bookmark and open…");
    final JLabel status = new JLabel(" ");
    private final Kubernetes kube;
    private SwingWorker<?, ?> pending;

    KubernetesPicker(Kubernetes kube) {
        super(new BorderLayout(8, 14));
        this.kube = kube;
        setBorder(BorderFactory.createEmptyBorder(18, 18, 18, 18));
        var refresh = new JButton("Refresh");
        var fields = new JPanel(new GridLayout(5, 1, 0, 10));
        fields.add(row("Context", contexts, refresh));
        namespaces.setEditable(true);
        fields.add(row("Namespace", namespaces, listPods));
        fields.add(row("Pod", pods, null));
        fields.add(row("Container", containers, addToTab));
        var labels = new JPanel(new BorderLayout(8, 0));
        labels.add(labelMode, BorderLayout.WEST);
        labelFilter.getAccessibleContext().setAccessibleName("Pod label, for example app=checkout");
        labelFilter.putClientProperty("JTextField.placeholderText", "app=checkout");
        labels.add(labelFilter, BorderLayout.CENTER);
        fields.add(labels);
        labelMode.addActionListener(e -> updateActions());
        labelFilter.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) {
                updateActions();
            }

            public void insertUpdate(DocumentEvent e) {
                updateActions();
            }

            public void removeUpdate(DocumentEvent e) {
                updateActions();
            }
        });
        add(fields, BorderLayout.NORTH);
        var selection = new JPanel(new BorderLayout(8, 6));
        var title = new JLabel("Combined tab · add up to " + Kubernetes.LIMIT + " containers");
        title.setLabelFor(feeds);
        selection.add(title, BorderLayout.NORTH);
        feeds.setVisibleRowCount(3);
        selection.add(new JScrollPane(feeds), BorderLayout.CENTER);
        var remove = new JButton("Remove");
        remove.setEnabled(false);
        feeds.addListSelectionListener(e -> remove.setEnabled(!feeds.isSelectionEmpty()));
        remove.addActionListener(e -> {
            var indices = feeds.getSelectedIndices();
            for (int i = indices.length - 1; i >= 0; i--) chosen.remove(indices[i]);
            pods.setEnabled(true);
            updateActions();
        });
        selection.add(remove, BorderLayout.EAST);
        selection.add(status, BorderLayout.SOUTH);
        add(selection, BorderLayout.CENTER);
        addToTab.addActionListener(e -> {
            chosen.addElement(selected());
            pods.setEnabled(chosen.size() < Kubernetes.LIMIT);
            feeds.ensureIndexIsVisible(chosen.size() - 1);
            pods.setSelectedIndex(-1);
            updateActions();
        });
        containers.addActionListener(e -> updateActions());
        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.add(save);
        actions.add(open);
        add(actions, BorderLayout.SOUTH);
        refresh.addActionListener(e -> refresh());
        contexts.addActionListener(e -> loadNamespaces());
        listPods.addActionListener(e -> loadPods());
        var editor = (JTextField) namespaces.getEditor().getEditorComponent();
        editor.addActionListener(e -> loadPods());
        editor.getDocument().addDocumentListener(new DocumentListener() {
            public void changedUpdate(DocumentEvent e) {
                clearPods();
            }

            public void insertUpdate(DocumentEvent e) {
                clearPods();
            }

            public void removeUpdate(DocumentEvent e) {
                clearPods();
            }
        });
        pods.addActionListener(e -> selectPod());
        refresh();
    }

    private JPanel row(String title, JComboBox<?> box, JButton action) {
        var line = new JPanel(new BorderLayout(10, 0));
        var label = new JLabel(title);
        label.setLabelFor(box);
        label.setPreferredSize(new Dimension(100, 30));
        box.setPreferredSize(new Dimension(350, 32));
        line.add(label, BorderLayout.WEST);
        line.add(box, BorderLayout.CENTER);
        if (action != null) line.add(action, BorderLayout.EAST);
        return line;
    }

    void cancel() {
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    @Override
    public void removeNotify() {
        cancel();
        super.removeNotify();
    }

    private <T> void load(String message, Callable<List<T>> read, Consumer<List<T>> display) {
        cancel();
        status.setText(message);
        pending = new SwingWorker<List<T>, Void>() {
            protected List<T> doInBackground() throws Exception {
                return read.call();
            }

            protected void done() {
                if (pending != this) return;
                pending = null;
                try {
                    display.accept(get());
                } catch (ExecutionException e) {
                    display.accept(List.of());
                    status.setText(e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        pending.execute();
    }

    private void refresh() {
        contexts.setModel(new DefaultComboBoxModel<>());
        loadNamespaces();
        load("Reading local contexts…", kube::contexts, items -> {
            var model = new DefaultComboBoxModel<String>();
            model.addAll(items);
            contexts.setModel(model);
            status.setText(
                    items.isEmpty()
                            ? "No contexts found. Check your kubeconfig."
                            : "Select a context to list namespaces.");
        });
    }

    private void loadNamespaces() {
        cancel();
        namespaces.setEnabled(false);
        namespaces.setModel(new DefaultComboBoxModel<>());
        clearPods();
        var context = (String) contexts.getSelectedItem();
        if (context == null) return;
        load("Listing namespaces…", () -> kube.namespaces(context), items -> {
            var model = new DefaultComboBoxModel<String>();
            model.addAll(items);
            namespaces.setModel(model);
            namespaces.setEnabled(true);
            status.setText("Select or enter a namespace, then choose List pods.");
        });
    }

    private String namespace() {
        return namespaces.getEditor().getItem().toString().strip();
    }

    private void clearPods() {
        cancel();
        labelMode.setSelected(false);
        labelFilter.setText("");
        chosen.clear();
        pods.setModel(new DefaultComboBoxModel<>());
        pods.setEnabled(false);
        selectPod();
        listPods.setEnabled(namespaces.isEnabled() && !namespace().isBlank());
        status.setText("Select or enter a namespace, then choose List pods.");
    }

    private void loadPods() {
        if (!listPods.isEnabled()) return;
        clearPods();
        String context = (String) contexts.getSelectedItem();
        String namespace = namespace();
        if (!Kubernetes.validLabel(namespace)) {
            status.setText("Enter a valid Kubernetes namespace.");
            return;
        }
        load("Listing pods…", () -> kube.pods(context, namespace), items -> {
            var model = new DefaultComboBoxModel<Kubernetes.Pod>();
            model.addAll(items);
            pods.setModel(model);
            pods.setEnabled(!items.isEmpty());
            updateActions();
            status.setText(items.isEmpty() ? "No pods in this namespace." : "Select a pod to follow its logs.");
            if (items.size() == 1) pods.setSelectedIndex(0);
        });
    }

    private void selectPod() {
        var pod = (Kubernetes.Pod) pods.getSelectedItem();
        containers.setModel(new DefaultComboBoxModel<>(
                pod == null ? new String[0] : pod.containers().toArray(String[]::new)));
        containers.setEnabled(pod != null);
        updateActions();
    }

    private void updateActions() {
        var target = selected();
        labelMode.setEnabled(chosen.isEmpty() && pods.isEnabled());
        labelFilter.setEnabled(labelMode.isSelected());
        if (labelMode.isSelected()) {
            addToTab.setEnabled(false);
            boolean valid = selection() != null;
            open.setEnabled(valid);
            save.setEnabled(valid);
            status.setText(
                    valid
                            ? "Follow this container in all matching pods, including replacements."
                            : "Select a container and enter a label such as app=checkout.");
            return;
        }
        boolean pendingAddition = target != null && !chosen.contains(target);
        addToTab.setEnabled(pendingAddition && chosen.size() < Kubernetes.LIMIT);
        boolean ready = !chosen.isEmpty() || target != null;
        open.setEnabled(ready);
        save.setEnabled(ready);
        if (!chosen.isEmpty()) {
            status.setText("Open only the " + chosen.size() + " listed container(s)."
                    + (pendingAddition && addToTab.isEnabled()
                            ? " Choose Add to tab to include the current selection."
                            : ""));
        } else if (target != null) status.setText("Open this container or add it to a combined tab.");
        else status.setText("Select a pod to follow its logs.");
    }

    Kubernetes.Selection selection() {
        if (labelMode.isSelected()) {
            var base = selected();
            if (base == null) return null;
            try {
                return new Kubernetes.ByLabel(
                        base.context(), base.namespace(), labelFilter.getText().strip(), base.container());
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
        if (chosen.isEmpty()) return selected();
        if (chosen.size() == 1) return chosen.firstElement();
        return new Kubernetes.Group(java.util.Collections.list(chosen.elements()));
    }

    Kubernetes.Target selected() {
        var pod = (Kubernetes.Pod) pods.getSelectedItem();
        if (pod == null || containers.getSelectedItem() == null) return null;
        return new Kubernetes.Target(
                (String) contexts.getSelectedItem(), namespace(), pod.name(), (String) containers.getSelectedItem());
    }
}
